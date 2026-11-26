"""An owned local Jupyter kernel whose input is a tiny non-Python language."""

import os
from pathlib import Path
import re
import sys

from ipykernel.kernelapp import IPKernelApp
from ipykernel.kernelbase import Kernel


class Calculator(Kernel):
    implementation = 'fixture-calculator'
    implementation_version = '1'
    language = 'calculator'
    language_version = '1'
    language_info = {'name': 'calculator', 'mimetype': 'text/plain', 'file_extension': '.calc'}
    banner = 'Owned calculator fixture'

    def do_execute(self, code, silent, store_history=True, user_expressions=None, allow_stdin=False, **kwargs):
        expression = re.fullmatch(r'add (-?\d+) (-?\d+)', code.strip())
        if expression is None:
            return {'status': 'error', 'ename': 'CalculatorSyntax', 'evalue': 'Expected add followed by two integers',
                    'traceback': []}
        if not silent:
            answer = sum(map(int, expression.groups()))
            self.send_response(self.iopub_socket, 'stream', {'name': 'stdout', 'text': f'fixture answer: {answer}\n'})
        return {'status': 'ok', 'execution_count': self.execution_count, 'payload': [], 'user_expressions': {}}


if __name__ == '__main__':
    Path(os.environ['KARYOFORGE_KERNEL_FIXTURE_MARKER']).write_text(sys.executable, encoding='utf-8')
    IPKernelApp.launch_instance(kernel_class=Calculator)
