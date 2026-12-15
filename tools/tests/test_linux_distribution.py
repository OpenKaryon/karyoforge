"""Validate Debian metadata, selected files and archive path boundaries."""

import io
import json
from pathlib import Path
import sys
import tarfile
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools"))

import linux_distribution as LINUX


class LinuxDistributionTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory(prefix="karyoforge Debian ")
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.archive = self.root / "platform.tar.gz"
        self.destination = self.root / "application"
        self.destination.mkdir()

    def add_file(self, archive, relative, contents=b"fixture", mode=0o644):
        item = tarfile.TarInfo(relative)
        item.size = len(contents)
        item.mode = mode
        archive.addfile(item, io.BytesIO(contents))

    def test_linux_lock_matches_shared_platform_and_python_pins(self):
        shared = json.loads((ROOT / "installer/windows-artifacts.json").read_text(encoding="utf-8"))
        inputs = {key: shared[key] for key in ("schemaVersion", "platformVersion", "platformBuild", "pythonPluginVersion")}
        inputs["pluginVersion"] = "0.1.0-SNAPSHOT"
        _, python, plugins = LINUX.pins(inputs)
        self.assertEqual(shared["artifacts"]["python"], python)
        self.assertIn("gradle", plugins)
        self.assertIn("maven", plugins)
        self.assertEqual("karyoforge_0.1.0~snapshot_amd64.deb", LINUX.package_name(inputs["pluginVersion"]))
        self.assertEqual("karyoforge_1.2.3_amd64.deb", LINUX.package_name("1.2.3"))
        inputs["platformBuild"] = "0.0.0"
        with self.assertRaisesRegex(ValueError, "disagree"):
            LINUX.pins(inputs)

    @unittest.skipUnless(hasattr(tarfile, "data_filter"), "The package builder needs the safe tar filter")
    def test_extraction_strips_the_sdk_root_and_keeps_only_selected_plugins(self):
        with tarfile.open(self.archive, "w:gz") as archive:
            self.add_file(archive, "idea-IC-test/bin/idea", mode=0o755)
            self.add_file(archive, "idea-IC-test/jbr/lib/libjcef.so")
            self.add_file(archive, "idea-IC-test/plugins/gradle/lib/gradle.jar")
            self.add_file(archive, "idea-IC-test/plugins/unused/lib/unused.jar")
        LINUX.extract_platform(self.archive, self.destination, "test", {"gradle"})
        self.assertTrue((self.destination / "bin/idea").is_file())
        self.assertTrue((self.destination / "plugins/gradle/lib/gradle.jar").is_file())
        self.assertFalse((self.destination / "plugins/unused").exists())
        self.assertFalse((self.destination / "jbr").exists())

    @unittest.skipUnless(hasattr(tarfile, "data_filter"), "The package builder needs the safe tar filter")
    def test_extraction_rejects_tar_traversal_and_links_outside_the_package(self):
        with tarfile.open(self.archive, "w:gz") as archive:
            self.add_file(archive, "idea-IC-test/../../escape")
        with self.assertRaisesRegex(ValueError, "Unsafe archive path"):
            LINUX.extract_platform(self.archive, self.destination, "test", set())

        link = tarfile.TarInfo("idea-IC-test/link")
        link.type = tarfile.SYMTYPE
        link.linkname = "../escape"
        with tarfile.open(self.archive, "w:gz") as archive:
            archive.addfile(link)
        with self.assertRaises(tarfile.FilterError):
            LINUX.extract_platform(self.archive, self.destination, "test", set())
        self.assertFalse((self.root / "escape").exists())


if __name__ == "__main__":
    unittest.main()
