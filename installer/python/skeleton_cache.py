"""KaryoForge additions embedded in the pinned PythonCore skeleton generator."""

import errno
import hashlib
import os
import time
from contextlib import contextmanager


@contextmanager
def _forge_sdk_lock(directory):
    """Workers are spawned inside the lock. Only the coordinating process acquires it."""
    try:
        os.makedirs(directory)
    except OSError as error:
        if error.errno != errno.EEXIST or not os.path.isdir(directory):
            raise
    with open(os.path.join(directory, '.generation.lock'), 'a+b') as handle:
        if os.name == 'nt':
            import msvcrt
            clock = getattr(time, 'monotonic', time.time)
            deadline = clock() + 300
            while True:
                try:
                    handle.seek(0)
                    msvcrt.locking(handle.fileno(), msvcrt.LK_NBLCK, 1)
                    break
                except IOError as error:
                    if error.errno not in (errno.EACCES, errno.EAGAIN) or clock() >= deadline:
                        raise
                    time.sleep(0.1)
        else:
            import fcntl
            fcntl.flock(handle.fileno(), fcntl.LOCK_EX)
        # Closing the descriptor also releases the lock on cancellation or process exit.
        yield


_FORGE_DIGEST = b'# KaryoForge SHA256 '


def _forge_stamp_builtin(path):
    with open(path, 'rb+') as stream:
        content = stream.read().replace(b'\r\n', b'\n')
        if not content.endswith(b'\n'):
            stream.write(b'\n')
            content += b'\n'
        stream.write(_FORGE_DIGEST + hashlib.sha256(content).hexdigest().encode('ascii') + b'\n')


def _forge_valid_builtin(path):
    with open(path, 'rb') as stream:
        content, marker, digest = stream.read().replace(b'\r\n', b'\n').rpartition(_FORGE_DIGEST)
    return bool(marker and digest == hashlib.sha256(content).hexdigest().encode('ascii') + b'\n')
