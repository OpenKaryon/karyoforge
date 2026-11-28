"""Transport boundaries and result integrity; never opens an IDE on the controller."""

import importlib.util
import base64
import os
import json
import contextlib
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import zipfile

SPEC = importlib.util.spec_from_file_location("ui_vm", Path(__file__).resolve().parents[1] / "ui_vm.py")
ui_vm = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(ui_vm)


class GuiControllerTest(unittest.TestCase):
    @unittest.skipUnless(os.name == "nt", "Requires the actual Windows PowerShell parser")
    def test_gui_scripts_parse_with_windows_powershell_without_executing_them(self):
        directory = Path(__file__).resolve().parents[2] / "uitest"
        script = """
        $ErrorActionPreference='Stop'
        foreach ($file in Get-ChildItem -LiteralPath DIRECTORY -Filter '*.ps1') {
            $tokens=$null; $errors=$null
            [Management.Automation.Language.Parser]::ParseFile($file.FullName,[ref]$tokens,[ref]$errors) | Out-Null
            if ($errors.Count) { $errors | ForEach-Object { Write-Output ($file.Name + ': ' + $_.Message) }; exit 1 }
        }
        """.replace("DIRECTORY", ui_vm.ps_string(str(directory)))
        encoded = base64.b64encode(script.encode("utf-16-le")).decode("ascii")
        result = subprocess.run(["powershell.exe", "-NoProfile", "-NonInteractive", "-EncodedCommand", encoded],
                                capture_output=True, text=True, errors="replace", timeout=30)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)

    def test_targeted_reruns_are_confined_to_public_classes_and_no_argument_methods(self):
        prefix = "org.openkaryon.karyoforge.uitest."
        method = prefix + "PythonEnvironmentUiTest#editorCompletionAndTypingUseTheConfiguredPythonProvider"
        self.assertEqual([method, prefix + "DistributionUiTest"],
                         ui_vm.parse_selectors(f" {method}, {prefix}DistributionUiTest,{method}, "))
        for invalid in ("other.package.Test", prefix + "Test#", prefix + "Test#method()",
                        prefix + "Test#method;cmd", prefix + "Test#one#two", prefix + "Test\n#method",
                        prefix + "Test --scan-classpath", prefix + "1Test", prefix.upper() + "Test"):
            with self.subTest(selector=invalid), self.assertRaises(ValueError):
                ui_vm.parse_selectors(invalid)

    def test_remote_values_cannot_inject_powershell_commands(self):
        self.assertEqual("'a''; Write-Output injection; '''", ui_vm.ps_string("a'; Write-Output injection; '"))
        for value in ("line\nbreak", "nul\0value", "carriage\rreturn"):
            with self.assertRaises(ValueError):
                ui_vm.ps_string(value)

    def test_an_explicit_vm_and_existing_key_are_required(self):
        for host in ("", "localhost;shutdown", "host@another", "vm\ncommand"):
            with self.assertRaises(ValueError):
                ui_vm.VmConnection(host, "test", Path("missing-key"))
        with self.assertRaises(ValueError):
            ui_vm.VmConnection("vm.example", "user", Path("missing-key"))

    def test_archive_escape_is_rejected_before_any_results_are_written(self):
        with tempfile.TemporaryDirectory(prefix="forge-gui-results-") as folder:
            root = Path(folder)
            archive = root / "bad.zip"
            with zipfile.ZipFile(archive, "w") as output:
                output.writestr("junit/TEST-safe.xml", "safe")
                output.writestr("../escape.txt", "unsafe")
            with self.assertRaises(ValueError):
                ui_vm.extract_results(archive, root / "results")
            self.assertFalse((root / "results").exists())
            for name in ("/absolute", "C:/absolute", "dir/file:stream", "..\\escape", "dir/.. /escape", "NUL.txt", "dir./file"):
                with self.assertRaises(ValueError):
                    ui_vm.validate_member(name)

    def test_empty_failed_and_skipped_gui_runs_never_count_as_success(self):
        with tempfile.TemporaryDirectory(prefix="forge-gui-junit-") as folder:
            root = Path(folder)
            junit = root / "junit"
            junit.mkdir()
            with self.assertRaises(ValueError):
                ui_vm.assert_junit_passed(root)
            report = junit / "TEST-suite.xml"
            for body in ("", "<testcase><skipped/></testcase>", "<testcase><failure/></testcase>", "<testcase><error/></testcase>"):
                report.write_text("<testsuite>" + body + "</testsuite>")
                with self.assertRaises(ValueError):
                    ui_vm.assert_junit_passed(root)
            report.write_text('<testsuite><testcase name="real-gui-case"/></testsuite>')
            self.assertEqual(1, ui_vm.assert_junit_passed(root))

    def test_nested_junit_containers_are_counted_once(self):
        with tempfile.TemporaryDirectory(prefix="forge-gui-nested-") as folder:
            root = Path(folder)
            (root / "junit").mkdir()
            (root / "junit/TEST-nested.xml").write_text('<testsuites tests="1"><testsuite tests="1"><testcase/></testsuite></testsuites>')
            self.assertEqual(1, ui_vm.assert_junit_passed(root))

    def test_runtime_cache_identity_survives_gradle_refreshing_file_timestamps(self):
        with tempfile.TemporaryDirectory(prefix="forge-stable-runtime-") as folder:
            root = Path(folder)
            runtime = root / "runtime"
            runtime.mkdir()
            library = runtime / "fixture.jar"
            library.write_bytes(b"owned runtime fixture")
            first = ui_vm.archive_tree(runtime, root / "first.zip")
            os.utime(library, (1700000000, 1700000000))
            second = ui_vm.archive_tree(runtime, root / "second.zip")
            self.assertEqual(ui_vm.digest(first), ui_vm.digest(second))
            library.write_bytes(b"changed runtime fixture")
            third = ui_vm.archive_tree(runtime, root / "third.zip")
            self.assertNotEqual(ui_vm.digest(first), ui_vm.digest(third))

    def test_vmware_diagnostics_redact_credentials_and_subprocess_arguments(self):
        with tempfile.TemporaryDirectory(prefix="forge-vmware-test-") as folder:
            root = Path(folder)
            vmx, executable = root / "test.vmx", root / "vmrun.exe"
            vmx.touch()
            executable.touch()
            with patch.dict(os.environ, {"KARYOFORGE_UI_GUEST_PASSWORD": "guest-secret",
                                         "KARYOFORGE_UI_VM_PASSWORD": "vm-secret"}):
                vm = ui_vm.VmwareConnection(vmx, "guest", executable)
            failure = subprocess.CompletedProcess([], 1, stdout="guest-secret vm-secret", stderr="")
            with patch.object(ui_vm.subprocess, "run", return_value=failure):
                with self.assertRaises(RuntimeError) as caught:
                    vm.copy("host.zip", "C:/owned/guest.zip")
            self.assertNotIn("guest-secret", str(caught.exception))
            self.assertNotIn("vm-secret", str(caught.exception))
            with patch.object(ui_vm.subprocess, "run", side_effect=subprocess.TimeoutExpired(vm.prefix, 1)):
                with self.assertRaises(RuntimeError) as caught:
                    vm.powershell("Get-Date", timeout=1)
            self.assertNotIn("secret", str(caught.exception))

    def test_vmware_requires_external_credentials_and_existing_inputs(self):
        with tempfile.TemporaryDirectory(prefix="forge-vmware-inputs-") as folder:
            root = Path(folder)
            vmx, executable = root / "test.vmx", root / "vmrun.exe"
            with self.assertRaises(ValueError):
                ui_vm.VmwareConnection(vmx, "guest", executable)
            vmx.touch()
            executable.touch()
            with patch.dict(os.environ, {"KARYOFORGE_UI_GUEST_PASSWORD": ""}):
                with self.assertRaisesRegex(ValueError, "process environment"):
                    ui_vm.VmwareConnection(vmx, "guest", executable)

    def test_vmware_file_operations_use_native_guest_paths(self):
        with tempfile.TemporaryDirectory(prefix="forge-vmware-paths-") as folder:
            root = Path(folder)
            vmx, executable = root / "test.vmx", root / "vmrun.exe"
            vmx.touch()
            executable.touch()
            with patch.dict(os.environ, {"KARYOFORGE_UI_GUEST_PASSWORD": "test-only"}):
                vm = ui_vm.VmwareConnection(vmx, "guest", executable)
            with patch.object(vm, "_call") as call:
                vm.copy("D:/controller/input.zip", "C:/owned/guest.zip")
                call.assert_called_once_with("copyFileFromHostToGuest", "D:/controller/input.zip", "C:\\owned\\guest.zip", timeout=1800)
                call.reset_mock()
                vm.copy("C:/owned/results.zip", "D:/controller/results.zip", download=True)
                call.assert_called_once_with("copyFileFromGuestToHost", "C:\\owned\\results.zip", "D:/controller/results.zip", timeout=1800)

    def test_vmware_background_powershell_requests_a_hidden_window(self):
        with tempfile.TemporaryDirectory(prefix="forge-vmware-hidden-") as folder:
            root = Path(folder)
            vmx, executable = root / "test.vmx", root / "vmrun.exe"
            vmx.touch()
            executable.touch()
            with patch.dict(os.environ, {"KARYOFORGE_UI_GUEST_PASSWORD": "test-only"}):
                vm = ui_vm.VmwareConnection(vmx, "guest", executable)
            def response(operation, *arguments, **options):
                if operation == "fileExistsInGuest":
                    return "The file exists."
                if operation == "copyFileFromGuestToHost":
                    Path(arguments[1]).write_text('{"ok":true,"output":"ready"}', encoding="utf-8")
                return ""
            with patch.object(vm, "_call", side_effect=response) as call:
                self.assertEqual("ready", vm.powershell("Write-Output 'ready'"))
            launch = next(entry.args for entry in call.call_args_list if entry.args[0] == "runProgramInGuest")
            index = launch.index("-WindowStyle")
            self.assertEqual("Hidden", launch[index + 1])


    @contextlib.contextmanager
    def vmware_fixture(self):
        with tempfile.TemporaryDirectory(prefix="forge-vmware-response-") as folder:
            root = Path(folder)
            vmx, executable = root / "test.vmx", root / "vmrun.exe"
            vmx.touch(); executable.touch()
            with patch.dict(os.environ, {"KARYOFORGE_UI_GUEST_PASSWORD": "test-only"}):
                yield ui_vm.VmwareConnection(vmx, "guest", executable)

    def test_vmware_response_can_arrive_after_the_launch_rpc_returns(self):
        with self.vmware_fixture() as vm:
            probes = 0
            operations = []
            def transport(operation, *arguments, **options):
                nonlocal probes
                operations.append(operation)
                self.assertLessEqual(options["timeout"], 3)
                if operation == "runProgramInGuest":
                    self.assertIn("-noWait", arguments)
                if operation == "fileExistsInGuest":
                    probes += 1
                    return "" if probes < 3 else "The file exists."
                if operation == "copyFileFromGuestToHost":
                    self.assertEqual(3, probes)
                    Path(arguments[1]).write_text(json.dumps({"ok": True, "output": "delayed result"}))
                return ""
            with patch.object(vm, "_call", side_effect=transport), patch.object(ui_vm.time, "sleep"):
                self.assertEqual("delayed result", vm.powershell("Write-Output result", timeout=3))
            self.assertEqual(1, operations.count("runProgramInGuest"))
            self.assertEqual("deleteFileInGuest", operations[-1])

    def test_vmware_missing_response_obeys_the_deadline_without_restarting_work(self):
        with self.vmware_fixture() as vm:
            clock = [0.0]
            def sleep(seconds):
                clock[0] += seconds
            with patch.object(vm, "_call", return_value="") as call, \
                    patch.object(ui_vm.time, "monotonic", side_effect=lambda: clock[0]), \
                    patch.object(ui_vm.time, "sleep", side_effect=sleep):
                with self.assertRaisesRegex(RuntimeError, "did not publish its response"):
                    vm.powershell("Write-Output pending", timeout=1)
            self.assertEqual(1, sum(c.args[0] == "runProgramInGuest" for c in call.call_args_list))
            self.assertFalse(any(c.args[0] == "copyFileFromGuestToHost" for c in call.call_args_list))
            self.assertEqual(1.0, clock[0])

    def test_vmware_guest_failure_and_transport_failure_remain_failures(self):
        with self.vmware_fixture() as vm:
            def transport(operation, *arguments, **options):
                if operation == "fileExistsInGuest":
                    return "The file exists."
                if operation == "copyFileFromGuestToHost":
                    Path(arguments[1]).write_text(json.dumps({"ok": False, "output": "explicit guest error"}))
                return ""
            with patch.object(vm, "_call", side_effect=transport):
                with self.assertRaisesRegex(RuntimeError, "explicit guest error"):
                    vm.powershell("throw failure", timeout=2)
            for code, stdout, stderr in ((1, "", "access denied"), (1, "unrecognized status", "")):
                with patch.object(ui_vm.subprocess, "run", return_value=subprocess.CompletedProcess([], code, stdout, stderr)):
                    with self.assertRaises(RuntimeError):
                        vm._call("fileExistsInGuest", "C:/owned/response.json")
            missing = subprocess.CompletedProcess([], 4294967295, "The file does not exist.\n", "")
            with patch.object(ui_vm.subprocess, "run", return_value=missing):
                self.assertEqual("", vm._call("fileExistsInGuest", "C:/owned/response.json"))
                with self.assertRaises(RuntimeError):
                    vm._call("copyFileFromGuestToHost", "C:/owned/input", "output")

    def test_vmware_transient_rpc_timeouts_never_duplicate_the_guest_command(self):
        for failed_operation in ("runProgramInGuest", "fileExistsInGuest", "copyFileFromGuestToHost", "deleteFileInGuest"):
            with self.subTest(operation=failed_operation), self.vmware_fixture() as vm:
                failed = False
                launches = 0
                def transport(operation, *arguments, **options):
                    nonlocal failed, launches
                    if operation == "runProgramInGuest":
                        launches += 1
                    if operation == failed_operation and not failed:
                        failed = True
                        raise ui_vm.VmwareTransportTimeout("temporary Tools stall")
                    if operation == "fileExistsInGuest":
                        return "The file exists."
                    if operation == "copyFileFromGuestToHost":
                        Path(arguments[1]).write_text(json.dumps({"ok": True, "output": "completed once"}))
                    return ""
                with patch.object(vm, "_call", side_effect=transport):
                    self.assertEqual("completed once", vm.powershell("owned command", timeout=3))
                self.assertTrue(failed)
                self.assertEqual(1, launches)
                if failed_operation == "deleteFileInGuest":
                    self.assertEqual(1, len(vm.retained_responses))
                    remote = next(iter(vm.retained_responses))
                    with patch.object(vm, "_call", return_value="") as cleanup:
                        vm.cleanup_responses()
                    self.assertFalse(vm.retained_responses)
                    self.assertEqual(("deleteFileInGuest", remote), cleanup.call_args.args)

    def test_vmware_cleanup_failure_does_not_replace_a_guest_script_error(self):
        with self.vmware_fixture() as vm:
            def transport(operation, *arguments, **options):
                if operation == "fileExistsInGuest":
                    return "The file exists."
                if operation == "copyFileFromGuestToHost":
                    Path(arguments[1]).write_text(json.dumps({"ok": False, "output": "actual guest failure"}))
                if operation == "deleteFileInGuest":
                    raise ui_vm.VmwareTransportTimeout("cleanup unavailable")
                return ""
            with patch.object(vm, "_call", side_effect=transport):
                with self.assertRaisesRegex(RuntimeError, "actual guest failure"):
                    vm.powershell("owned failing command", timeout=3)
            self.assertEqual(1, len(vm.retained_responses))

    def test_vmware_completion_uses_file_operations_and_handles_transient_timeouts(self):
        with self.vmware_fixture() as vm:
            probes = 0
            operations = []
            def transport(operation, *arguments, **options):
                nonlocal probes
                operations.append(operation)
                if operation == "fileExistsInGuest":
                    probes += 1
                    if probes == 1:
                        raise ui_vm.VmwareTransportTimeout("busy guest operations")
                    return "The file exists."
                if operation == "copyFileFromGuestToHost":
                    Path(arguments[1]).write_text("0\n")
                return ""
            with patch.object(vm, "_call", side_effect=transport):
                self.assertEqual("0", vm.completion("C:/owned/results/exit-code.txt", timeout=2))
            self.assertNotIn("runProgramInGuest", operations)
            with patch.object(vm, "_call", return_value=""):
                self.assertIsNone(vm.completion("C:/owned/results/exit-code.txt", timeout=2))

    def test_completion_markers_require_an_actual_valid_exit_code(self):
        self.assertIsNone(ui_vm._completion_code("  "))
        for value in ("0\r\n", "1", "255", "256", "-1", "-1073741819", "4294967295"):
            self.assertEqual(value.strip(), ui_vm._completion_code(value))
        for value in ("4294967296", "-2147483649", "failed", "0\n1", "１２", "0" * 8192):
            with self.subTest(value=value[:12]), self.assertRaises(ValueError):
                ui_vm._completion_code(value)

    def test_ssh_completion_keeps_its_quoted_powershell_transport(self):
        vm = object.__new__(ui_vm.VmConnection)
        with patch.object(vm, "powershell", return_value="1") as call:
            self.assertEqual("1", vm.completion("C:/owned/it's/exit-code.txt", timeout=2))
        self.assertIn("it''s", call.call_args.args[0])
        self.assertEqual(2, call.call_args.kwargs["timeout"])

if __name__ == "__main__":
    unittest.main()
