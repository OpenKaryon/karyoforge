"""Distribution boundaries: pinned artifacts, extraction and owned-stage cleanup."""

import hashlib
import importlib.util
import json
from pathlib import Path
import stat
import sys
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile, ZipInfo


ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools"))
import distribution_support

SPEC = importlib.util.spec_from_file_location("windows_distribution", ROOT / "tools/windows_distribution.py")
WINDOWS = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(WINDOWS)


class WindowsDistributionTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="forge distribution ")
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)

    def test_vm_profile_replaces_only_its_defaults_once(self):
        options = self.root / "example.vmoptions"
        options.write_text("-Xmx2048m\n-Xms128m\n-XX:ReservedCodeCacheSize=512m\n"
                           "-XX:JbrShrinkingGcMaxHeapFreeRatio=40\n-Didea.paged.storage.page.size=2\n")
        distribution_support.configure_vm(options)
        before = options.read_bytes()
        distribution_support.configure_vm(options)
        self.assertEqual(before, options.read_bytes())
        lines = options.read_text().splitlines()
        for key, value in (("-Xmx", "768m"), ("-Xms", "64m"), ("-XX:JbrShrinkingGcMaxHeapFreeRatio=", "20"),
                           ("-Didea.paged.storage.page.size=", "1"), ("-XX:ReservedCodeCacheSize=", "512m")):
            self.assertEqual([key + value], [line for line in lines if line.startswith(key)])

    def test_standalone_jbr_must_match_identity_and_exclude_chromium(self):
        pin = json.loads((ROOT / "installer/windows-artifacts.json").read_text())["artifacts"]["jbr"]
        release = self.root / "release"
        release.write_text('OS_ARCH="x86_64"\nOS_NAME="Linux"\n')
        with self.assertRaisesRegex(ValueError, "version"):
            distribution_support.validate_jbr(self.root, pin)
        release.write_text(f'OS_ARCH="x86_64"\nOS_NAME="Windows"\nJAVA_RUNTIME_VERSION="{pin["runtimeVersion"]}"\n')
        for name in ("bin/java.exe", "lib/modules", "legal/java.base/LICENSE"):
            path = self.root / name
            path.parent.mkdir(parents=True)
            path.touch()
        distribution_support.validate_jbr(self.root, pin)
        (self.root / "bin/libcef.dll").touch()
        with self.assertRaisesRegex(ValueError, "Chromium"):
            distribution_support.validate_jbr(self.root, pin)

    def test_required_plugins_and_compiler_outside_lib(self):
        lock = json.loads((ROOT / "installer/windows-artifacts.json").read_text())
        self.assertLessEqual(distribution_support.REQUIRED_PLUGINS, set(lock["bundledPlugins"]) | {"python-ce", "karyoforge"})
        with self.assertRaisesRegex(ValueError, "Kotlin/kotlinc/lib/kotlin-compiler.jar"):
            distribution_support.jar_inventory(self.root, "1.0.0")

    def test_git_runtime_requires_both_archive_pins(self):
        target = self.root / distribution_support.GIT_JAR
        target.parent.mkdir(parents=True)
        target.write_bytes(b"unexpected archive")
        replacement = self.root / "replacement.jar"
        replacement.write_bytes(b"invalid")
        with self.assertRaisesRegex(ValueError, "staged Git"):
            distribution_support.install_git_runtime(self.root, replacement)
        with patch.object(distribution_support, "sha256", side_effect=[distribution_support.GIT_ORIGINAL, "unknown"]):
            with self.assertRaisesRegex(ValueError, "generated Git"):
                distribution_support.install_git_runtime(self.root, replacement)
        self.assertEqual(target.read_bytes(), b"unexpected archive")

    def test_platform_runtime_requires_both_archive_pins(self):
        target = self.root / "lib/app-client.jar"
        target.parent.mkdir()
        target.write_bytes(b"unexpected archive")
        replacement = self.root / "replacement.jar"
        replacement.write_bytes(b"invalid")
        with self.assertRaisesRegex(ValueError, "staged platform"):
            distribution_support.install_client_runtime(self.root, replacement)
        with patch.object(distribution_support, "sha256", side_effect=[distribution_support.CLIENT_ORIGINAL, "unknown"]):
            with self.assertRaisesRegex(ValueError, "generated platform"):
                distribution_support.install_client_runtime(self.root, replacement)
        self.assertEqual(target.read_bytes(), b"unexpected archive")

    def test_python_runtime_rejects_unexpected_staged_or_generated_code(self):
        target = self.root / "plugins/python-ce/lib/python-ce.jar"
        target.parent.mkdir(parents=True)
        target.write_bytes(b"unexpected archive")
        replacement = self.root / "replacement.jar"
        replacement.write_bytes(b"invalid")
        with self.assertRaisesRegex(ValueError, "staged PythonCore"):
            distribution_support.install_python_runtime(self.root, replacement)
        with patch.object(distribution_support, "sha256", side_effect=[
            "134a18a12a3860a1395dcf327667220743e6c9e8f3fa50c6604884797c93070c", "unknown",
        ]):
            with self.assertRaisesRegex(ValueError, "generated PythonCore"):
                distribution_support.install_python_runtime(self.root, replacement)
        self.assertEqual(target.read_bytes(), b"unexpected archive")

    def test_skeleton_cache_reuses_one_sdk_without_sharing_failure_stamps(self):
        source = b"cache = os.path.join(os.path.dirname(self.output_dir), CACHE_DIR_NAME)\n"
        patched = distribution_support._sdk_cache_path(source)

        def cache_for(directory):
            from types import SimpleNamespace
            import os
            scope = {"os": os, "self": SimpleNamespace(output_dir=str(directory)), "CACHE_DIR_NAME": "cache"}
            exec(patched, scope)
            return Path(scope["cache"])

        alpha = cache_for(self.root / "111")
        beta = cache_for(self.root / "222")
        self.assertEqual(alpha, cache_for(self.root / "111"))
        self.assertEqual(alpha.parent, self.root / "cache")
        self.assertNotEqual(alpha, beta)
        alpha.mkdir(parents=True)
        (alpha / ".failed__time").touch()
        self.assertFalse((beta / ".failed__time").exists())

    def test_skeleton_patch_rejects_drift_without_mutation(self):
        helper = self.root / "core.py"
        source = b"cache = os.path.join(os.path.dirname(self.output_dir), CACHE_DIR_NAME)\n"
        helper.write_bytes(source)
        with self.assertRaisesRegex(ValueError, "generator input"):
            distribution_support.isolate_skeleton_cache(helper)
        with patch.object(distribution_support, "GENERATOR_ORIGINAL", distribution_support.sha256(helper)):
            with self.assertRaisesRegex(ValueError, "generator input"):
                distribution_support.isolate_skeleton_cache(helper)
        with patch.object(distribution_support, "GENERATOR_ORIGINAL", distribution_support.sha256(helper)), \
                patch.object(distribution_support, "_generator_source", return_value=b"unexpected"):
            with self.assertRaisesRegex(ValueError, "generator output"):
                distribution_support.isolate_skeleton_cache(helper)
        self.assertEqual(helper.read_bytes(), source)

    def test_skeleton_integrity_survives_windows_copy_and_rejects_truncation(self):
        source = ROOT / "installer/python/skeleton_cache.py"
        spec = importlib.util.spec_from_file_location("skeleton_cache", source)
        cache = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(cache)
        stub = self.root / "time.py"
        header = b"# by generator 1.147\n"
        stub.write_bytes(header + b"def time(): pass\n")
        self.assertFalse(cache._forge_valid_builtin(stub))
        cache._forge_stamp_builtin(stub)
        valid = stub.read_bytes()
        self.assertTrue(cache._forge_valid_builtin(stub))
        stub.write_bytes(valid.replace(b"\n", b"\r\n"))
        self.assertTrue(cache._forge_valid_builtin(stub))
        for damaged in (header, valid[:-4], valid.replace(b"time", b"gone"), b"\xff"):
            stub.write_bytes(damaged)
            self.assertFalse(cache._forge_valid_builtin(stub))

    def test_archive_traversal_is_rejected_before_extracting_any_file(self):
        source = self.root / "input.zip"
        with ZipFile(source, "w") as archive:
            archive.writestr("ordinary.txt", "allowed")
            archive.writestr("../outside.txt", "must not escape")
        destination = self.root / "output"
        with self.assertRaisesRegex(ValueError, "Unsafe archive path"):
            WINDOWS.extract(source, destination)
        self.assertFalse(destination.exists())
        self.assertFalse((self.root / "outside.txt").exists())

    def test_windows_absolute_ads_and_backslash_paths_are_rejected(self):
        for name in ("C:/outside", "/outside", "safe:stream", "safe\\..\\outside", "file. "):
            with self.subTest(name=name), self.assertRaises(ValueError):
                distribution_support.archive_path(name)

    def test_archive_symlink_is_rejected(self):
        source = self.root / "links.zip"
        with ZipFile(source, "w") as archive:
            entry = ZipInfo("link")
            entry.create_system = 3
            entry.external_attr = (stat.S_IFLNK | 0o777) << 16
            archive.writestr(entry, "../../outside")
        with self.assertRaisesRegex(ValueError, "symlink"):
            WINDOWS.extract(source, self.root / "output")

    def test_source_stamp_and_all_build_inputs_must_match(self):
        archive = self.root / "fixture.zip"
        archive.write_bytes(b"fixture")
        sha = distribution_support.sha256(archive)
        inputs = dict(sourceSha256="a" * 64, pluginSha256=sha, brandingSha256=sha, pythonRuntimeSha256=sha)
        marker = distribution_support.build_identity(inputs, archive, archive, archive)
        for key in inputs:
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, key):
                distribution_support.verify_identity(marker, {**inputs, key: "b" * 64})
        marker.update(version="1", jarSha256={"lib/karyoforge-branding.jar": sha, "plugins/python-ce/lib/python-ce.jar": sha})
        plugin = self.root / "plugins/karyoforge/lib/karyoforge-1.jar"
        plugin.parent.mkdir(parents=True)
        with ZipFile(plugin, "w") as jar:
            jar.writestr("META-INF/karyoforge-source.sha256", inputs["sourceSha256"] + "\n")
        distribution_support.verify_stamp(self.root, marker)
        with self.assertRaisesRegex(ValueError, "source stamp"):
            distribution_support.verify_stamp(self.root, {**marker, "sourceSha256": "b" * 64})
        with self.assertRaisesRegex(ValueError, "archive mismatch"):
            distribution_support.verify_stamp(self.root, {**marker, "brandingSha256": "b" * 64})
        archive.write_bytes(b"substitution")
        with self.assertRaisesRegex(ValueError, "pluginSha256"):
            distribution_support.build_identity(inputs, archive, archive, archive)

    def test_extract_filters_test_resources_but_keeps_runtime_helpers(self):
        source = self.root / "python.zip"
        with ZipFile(source, "w") as archive:
            archive.writestr("python-ce/helpers/pydev/pydevd.py", "runtime")
            archive.writestr("python-ce/helpers/testResources/nested/test.py", "fixture")
        destination = self.root / "plugins"
        WINDOWS.extract(source, destination, lambda path: path.parts[:3] != ("python-ce", "helpers", "testResources"))
        self.assertTrue((destination / "python-ce/helpers/pydev/pydevd.py").is_file())
        self.assertFalse((destination / "python-ce/helpers/testResources").exists())

    def test_recursive_cleanup_requires_exact_owned_stage_and_identity(self):
        work = self.root / "work"
        stage = work / "app"
        stage.mkdir(parents=True)
        (stage / "project.py").write_text("keep")
        with patch.object(WINDOWS.shutil, "rmtree") as remove:
            with self.assertRaisesRegex(ValueError, "owned application stage"):
                WINDOWS.remove_owned_stage(stage, work)
            (stage / WINDOWS.MARKER).write_text(json.dumps({"pluginId": "another.product"}))
            with self.assertRaisesRegex(ValueError, "ownership marker"):
                WINDOWS.remove_owned_stage(stage, work)
            (stage / WINDOWS.MARKER).write_text(json.dumps({"pluginId": WINDOWS.PUBLIC_ID}))
            with self.assertRaises(ValueError):
                WINDOWS.remove_owned_stage(stage, self.root / "other")
            remove.assert_not_called()
            WINDOWS.remove_owned_stage(stage, work)
            remove.assert_called_once_with(stage.resolve())

    def test_matching_gradle_cache_artifact_needs_no_download(self):
        archive = self.root / "gradle cached.zip"
        archive.write_bytes(b"verified archive")
        spec = {"name": "sdk.zip", "sha256": WINDOWS.sha256(archive), "url": "https://example.invalid/sdk"}
        with patch.object(distribution_support.urllib.request, "urlopen") as request:
            self.assertEqual(archive, WINDOWS.artifact(spec, self.root / "downloads", [archive]))
            request.assert_not_called()

    def test_gradle_and_packaging_version_disagreement_is_a_failure(self):
        lock = json.loads((ROOT / "installer/windows-artifacts.json").read_text())
        inputs = {key: lock[key] for key in ("schemaVersion", "platformVersion", "platformBuild", "pythonPluginVersion")}
        inputs["pluginVersion"] = "0.1.0-SNAPSHOT"
        WINDOWS.validate_inputs(inputs, lock)
        inputs["platformBuild"] = "252.0.1"
        with self.assertRaisesRegex(ValueError, "disagree"):
            WINDOWS.validate_inputs(inputs, lock)


if __name__ == "__main__":
    unittest.main()
