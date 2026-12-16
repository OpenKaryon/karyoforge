"""Owned local Jupyter client. JSON lines on stdio are a private IDE protocol."""

from __future__ import annotations

import base64
import json
import os
from pathlib import Path
import queue
import re
import sys
import threading
import time
import uuid

PROTOCOL = 1
MAX_FRAME = 16 * 1024 * 1024
MAX_OUTPUT = 8 * 1024 * 1024
MAX_OUTPUTS = 1000
MAX_SPEC_BYTES = 65_536
MAX_SPECS = 128
SPEC_NAME = re.compile(r'[a-z0-9._-]{1,128}')


def read_registered_spec(directory: str) -> dict:
    document = Path(directory) / 'kernel.json'
    if not document.is_file():
        raise ValueError('Missing registered kernel.json')
    with document.open('rb') as source:
        raw = source.read(MAX_SPEC_BYTES + 1)
    if len(raw) > MAX_SPEC_BYTES:
        raise ValueError('Registered kernelspec exceeds its size limit')
    data = json.loads(raw)
    if not isinstance(data, dict):
        raise ValueError('Invalid registered kernelspec')
    for key, limit in (('display_name', 240), ('language', 80)):
        value = data.get(key, '')
        if (not isinstance(value, str) or len(value) > limit or
                any(not char.isprintable() for char in value)):
            raise ValueError('Invalid kernelspec display metadata')
    argv = data.get('argv')
    if (not isinstance(argv, list) or not 1 <= len(argv) <= 64 or not argv[0] or
            any(not isinstance(arg, str) or len(arg) > 8192 or '\0' in arg for arg in argv)):
        raise ValueError('Invalid kernelspec command')
    env = data.get('env', {})
    if not isinstance(env, dict) or len(env) > 64 or any(
            not isinstance(value, str) or '\0' in key or '=' in key or '\0' in value
            for key, value in env.items()):
        raise ValueError('Invalid kernelspec environment')
    metadata = data.get('metadata', {})
    if not isinstance(metadata, dict):
        raise ValueError('Invalid kernelspec metadata')
    provisioner = metadata.get('kernel_provisioner', {})
    if (not isinstance(provisioner, dict) or provisioner.get('provisioner_name', 'local-provisioner') != 'local-provisioner'
            or provisioner.get('config', {})):
        raise ValueError('Only the default local kernel provisioner is supported')
    interrupt = data.get('interrupt_mode', 'signal')
    if interrupt not in ('signal', 'message'):
        raise ValueError('Invalid kernelspec interrupt mode')
    return dict(argv=argv, env=env, display_name=data.get('display_name', ''),
                language=data.get('language', ''), interrupt_mode=interrupt,
                metadata={'kernel_provisioner': {'provisioner_name': 'local-provisioner'}})


def discover() -> int:
    from jupyter_client.kernelspec import KernelSpecManager
    locations = KernelSpecManager(ensure_native_kernel=False).find_kernel_specs()
    choices = []
    remaining = 60_000
    for name, directory in sorted(locations.items())[:MAX_SPECS]:
        if not SPEC_NAME.fullmatch(name):
            continue
        try:
            spec = read_registered_spec(directory)
        except (ValueError, OSError, RecursionError):
            continue
        choice = json.dumps(dict(name=name, display=spec['display_name'] or name, language=spec['language']),
                            separators=(',', ':'))
        remaining -= len(choice) + 1
        if remaining < 0:
            break
        choices.append(choice)
    print('[' + ','.join(choices) + ']')
    return 0


def main() -> int:
    from jupyter_client import KernelManager
    from jupyter_client.kernelspec import KernelSpec, KernelSpecManager

    token, runtime_path, registered_name = sys.argv[1:4]
    long_directory = sys.argv[4] if len(sys.argv) == 5 else None
    runtime = Path(runtime_path).resolve()
    incoming: queue.Queue = queue.Queue(maxsize=32)

    def emit(event: str, **payload) -> None:
        frame = json.dumps(dict(protocol=PROTOCOL, token=token, event=event, **payload),
                           ensure_ascii=True, allow_nan=False, separators=(',', ':'))
        if len(frame) > MAX_FRAME:
            raise ValueError('Kernel protocol frame exceeds its bound')
        sys.stdout.write(frame + '\n')
        sys.stdout.flush()

    def read_commands() -> None:
        try:
            pending = bytearray()
            while True:
                # Raw descriptor reads avoid a daemon holding Python's buffered stdin lock at exit.
                chunk = os.read(sys.stdin.fileno(), 65536)
                if not chunk:
                    incoming.put({'command': 'shutdown'})
                    return
                pending.extend(chunk)
                if len(pending) > MAX_FRAME and b'\n' not in pending:
                    raise ValueError('IDE command exceeds its frame bound')
                while b'\n' in pending:
                    line, _, rest = pending.partition(b'\n')
                    pending = bytearray(rest)
                    if len(line) > MAX_FRAME:
                        raise ValueError('IDE command exceeds its frame bound')
                    message = json.loads(line)
                    if message.get('protocol') != PROTOCOL or message.get('token') != token:
                        raise ValueError('Invalid IDE protocol identity')
                    incoming.put(message)
                    if message.get('command') == 'shutdown':
                        return
        except Exception:
            incoming.put({'command': 'shutdown'})

    class LocalSpecManager(KernelSpecManager):
        def get_kernel_spec(self, kernel_name):
            if registered_name:
                directory = self.find_kernel_specs().get(kernel_name)
                if directory is None:
                    raise ValueError('The selected registered local kernel is missing')
                return KernelSpec(resource_dir=directory, **read_registered_spec(directory))
            argv = [sys.executable, '-I', '-m', 'ipykernel_launcher']
            if long_directory:
                # CreateProcess must start both processes in a short directory.
                # Pass the path as data, outside Jupyter's command templating.
                bootstrap = ("import os, runpy; "
                             "os.chdir(os.environ.pop('KARYOFORGE_NOTEBOOK_CWD')); "
                             "runpy.run_module('ipykernel_launcher', run_name='__main__', alter_sys=True)")
                argv = [sys.executable, '-I', '-c', bootstrap]
            return KernelSpec(argv=argv + ['-f', '{connection_file}'],
                              display_name='KaryoForge local Python', language='python',
                              interrupt_mode='signal', env={})

    manager = KernelManager(kernel_name=registered_name or 'karyoforge-local',
                            kernel_spec_manager=LocalSpecManager(ensure_native_kernel=False),
                            connection_file=str(runtime / 'connection.json'), ip='127.0.0.1')
    client = None
    active = None
    callback = None
    idle = False
    reply = None
    output_bytes = 0
    output_count = 0
    output_limited = False
    pending_input = None
    interrupted = False
    try:
        # The bridge owns the connection and keeps kernel stdout off its protocol stream.
        environment = dict(os.environ)
        environment.update(IPYTHONDIR=str(runtime / 'ipython'), JUPYTER_CONFIG_DIR=str(runtime / 'config'),
                           JUPYTER_RUNTIME_DIR=str(runtime), PYTHONNOUSERSITE='1')
        working_directory = os.getcwd()
        if long_directory:
            if not os.path.isdir(long_directory):
                raise OSError('The notebook working directory is unavailable.')
            if registered_name:
                # Arbitrary kernelspec commands cannot be rewritten as Python.
                # Only use a short alias when it refers to the same directory.
                import ctypes
                alias = ctypes.create_unicode_buffer(259)
                size = ctypes.windll.kernel32.GetShortPathNameW(long_directory, alias, len(alias))
                if not 0 < size < len(alias) or not os.path.samefile(alias.value, long_directory):
                    raise OSError('This registered kernel needs a shorter Windows path. '
                                  'Choose the local Python kernel or shorten the notebook directory.')
                working_directory = alias.value
            else:
                environment['KARYOFORGE_NOTEBOOK_CWD'] = long_directory
        manager.start_kernel(cwd=working_directory, env=environment, stdout=-3, stderr=-3)
        client = manager.client()
        client.start_channels()
        client.wait_for_ready(timeout=120)
        threading.Thread(target=read_commands, name='notebook-commands', daemon=True).start()
        emit('ready')
        last_alive = time.monotonic()
        while True:
            try:
                command = incoming.get_nowait()
            except queue.Empty:
                command = None
            if command:
                kind = command.get('command')
                if kind == 'shutdown':
                    break
                if kind == 'execute':
                    if active is not None:
                        raise ValueError('Only one cell may execute at a time')
                    request = command['request']
                    code = command['code']
                    if not isinstance(request, str) or not isinstance(code, str) or len(code) > 1_000_000:
                        raise ValueError('Invalid cell execution request')
                    active = (request, client.execute(code, store_history=True, allow_stdin=True,
                                                      stop_on_error=True))
                    idle, reply = False, None
                    pending_input, interrupted = None, False
                    output_bytes, output_count, output_limited = 0, 0, False
                elif kind == 'interrupt' and (active or callback):
                    interrupted = True
                    pending_input = None
                    manager.interrupt_kernel()
                elif kind == 'widget':
                    if active or callback:
                        raise ValueError('Widget callbacks and cell execution must be serialized')
                    content = {'comm_id': command['id'], 'data': command['data']}
                    message = client.session.msg('comm_msg', content, metadata={'version': '2.1.0'})
                    callback = (command['request'], message['header']['msg_id'])
                    output_bytes, output_count, output_limited = 0, 0, False
                    client.shell_channel.send(message)
                elif kind == 'input':
                    if active and pending_input and command.get('request') == active[0] and command.get('inputId') == pending_input:
                        value = command.get('value')
                        if not isinstance(value, str) or len(value) > 65536:
                            raise ValueError('Input response exceeds its bound')
                        client.input(value)
                        pending_input = None
                elif kind not in ('interrupt',):
                    raise ValueError('Unsupported IDE command')
            try:
                message = client.get_iopub_msg(timeout=0.02)
            except queue.Empty:
                message = None
            if message:
                parent = message.get('parent_header', {}).get('msg_id', '')
                kind, content = message['msg_type'], message['content']
                if kind in ('comm_open', 'comm_msg', 'comm_close'):
                    buffers = message.get('buffers', [])
                    if len(buffers) > 512 or sum(len(buffer) for buffer in buffers) > MAX_OUTPUT // 2:
                        emit('widget', type='limited')
                    else:
                        encoded_buffers = [base64.b64encode(buffer).decode('ascii') for buffer in buffers]
                        try:
                            emit('widget', type=kind, content=content, buffers=encoded_buffers)
                        except ValueError:
                            emit('widget', type='limited')
                elif callback and parent == callback[1]:
                    if kind == 'status' and content.get('execution_state') == 'idle':
                        emit('widget', type='done', request=callback[0])
                        callback = None
                    elif kind in ('stream', 'display_data', 'execute_result', 'error', 'update_display_data', 'clear_output'):
                        output = dict(content, output_type=kind)
                        output_bytes += len(json.dumps(output, ensure_ascii=True, allow_nan=False))
                        output_count += 1
                        if output_bytes <= MAX_OUTPUT and output_count <= MAX_OUTPUTS:
                            emit('widget', type='clear' if kind == 'clear_output' else 'output', parent=parent, payload=output)
                        elif not output_limited:
                            emit('widget', type='limited')
                            output_limited = True
                elif active and parent == active[1]:
                    request = active[0]
                    if kind == 'status' and content.get('execution_state') == 'idle':
                        idle = True
                    elif kind == 'execute_input':
                        emit('count', request=request, count=content.get('execution_count'))
                    elif kind == 'clear_output':
                        emit('clear', request=request, wait=bool(content.get('wait', False)), parent=parent)
                        output_limited = False
                    elif kind in ('stream', 'display_data', 'execute_result', 'error', 'update_display_data'):
                        output = dict(content, output_type=kind)
                        transient = output.pop('transient', {})
                        display_id = transient.get('display_id') if isinstance(transient, dict) else None
                        if not isinstance(display_id, str) or len(display_id) > 1024:
                            display_id = None
                        encoded = json.dumps(output, ensure_ascii=True, allow_nan=False)
                        output_bytes += len(encoded)
                        output_count += 1
                        if output_bytes <= MAX_OUTPUT and output_count <= MAX_OUTPUTS:
                            if kind == 'update_display_data':
                                if display_id is not None:
                                    emit('display_update', request=request, displayId=display_id,
                                         data=content.get('data', {}), metadata=content.get('metadata', {}), parent=parent)
                            elif display_id is not None:
                                emit('output', request=request, output=output, displayId=display_id, parent=parent)
                            else:
                                emit('output', request=request, output=output, parent=parent)
                        elif not output_limited:
                            emit('output', request=request, output={'output_type': 'stream', 'name': 'stderr',
                                 'text': '[KaryoForge output limit reached; further output is not saved.]\\n'})
                            output_limited = True
            if active:
                request, message_id = active
                try:
                    message = client.get_stdin_msg(timeout=0)
                except queue.Empty:
                    message = None
                if message and not interrupted and message.get('parent_header', {}).get('msg_id') == message_id and message['msg_type'] == 'input_request':
                    content = message['content']
                    pending_input = uuid.uuid4().hex
                    emit('input', request=request, inputId=pending_input, prompt=str(content.get('prompt', ''))[:2048],
                         password=bool(content.get('password', False)))
                try:
                    message = client.get_shell_msg(timeout=0)
                except queue.Empty:
                    message = None
                if message and message.get('parent_header', {}).get('msg_id') == message_id and message['msg_type'] == 'execute_reply':
                    reply = message['content']
                if idle and reply is not None:
                    emit('done', request=request, status=reply.get('status', 'error'), count=reply.get('execution_count'))
                    active = None
                    pending_input = None
            if time.monotonic() - last_alive > 1:
                if not manager.is_alive():
                    raise RuntimeError('The owned local kernel exited')
                last_alive = time.monotonic()
    except Exception as failure:
        emit('fatal', message=f'{type(failure).__name__}: {failure}')
        return 1
    finally:
        if client is not None:
            client.stop_channels()
        if manager.has_kernel:
            manager.shutdown_kernel(now=True)
        manager.cleanup_resources()
    return 0


if __name__ == '__main__':
    if sys.argv[1:] == ['--discover']:
        try:
            raise SystemExit(discover())
        except Exception:
            print('Unable to read local kernelspecs. Check jupyter_client in the selected Python.', file=sys.stderr)
            raise SystemExit(1) from None
    raise SystemExit(main())
