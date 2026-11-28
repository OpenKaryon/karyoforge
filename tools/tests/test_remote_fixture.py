"""Ownership and dispatch boundaries for the real SSH/Slurm acceptance fixture."""

import copy
import importlib.util
import json
import os
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

TOOLS = Path(__file__).resolve().parents[1]
if str(TOOLS) not in sys.path:
    sys.path.insert(0, str(TOOLS))
SPEC = importlib.util.spec_from_file_location("remote_fixture", TOOLS / "remote_fixture.py")
remote_fixture = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(remote_fixture)


class RemoteFixtureTest(unittest.TestCase):
    def metadata(self, fixture):
        return {"Id": "a" * 64, "Name": "/" + fixture.name, "Image": "sha256:" + "b" * 64,
                "Config": {"Labels": {remote_fixture.LABEL: "remote", remote_fixture.OWNER: fixture.owner}},
                "State": {"Running": True},
                "NetworkSettings": {"Ports": {"22/tcp": [{"HostIp": "127.0.0.1", "HostPort": "22022"}]}}}

    def fixture(self, root):
        return remote_fixture.Fixture(Path(root) / "owned", Path(sys.executable), create=True)

    def test_generated_material_cannot_be_created_in_nonignored_source(self):
        with tempfile.TemporaryDirectory() as root:
            target = Path(root) / "public-source"
            with patch.object(remote_fixture, "ROOT", Path(root)), \
                    patch.object(remote_fixture.subprocess, "run") as run:
                with self.assertRaisesRegex(ValueError, "ignored"):
                    remote_fixture.Fixture(target, Path(sys.executable), create=True)
                run.assert_not_called()
            self.assertFalse(target.exists())

    def test_unrecognized_directory_is_not_repurposed(self):
        with tempfile.TemporaryDirectory() as root:
            directory = Path(root) / "unrelated"
            directory.mkdir()
            original = directory / "important.txt"
            original.write_text("retain unrelated data", encoding="utf-8")
            with patch.object(remote_fixture.subprocess, "run") as run:
                with self.assertRaisesRegex(ValueError, "unrecognized"):
                    remote_fixture.Fixture(directory, Path(sys.executable), create=True)
                run.assert_not_called()
            self.assertEqual("retain unrelated data", original.read_text(encoding="utf-8"))

    def test_container_identity_requires_the_exact_owner_name_image_and_id(self):
        with tempfile.TemporaryDirectory() as root:
            fixture = self.fixture(root)
            item = self.metadata(fixture)
            self.assertEqual(item["Id"], remote_fixture.validate_container(
                item, fixture.owner, fixture.name, item["Image"], item["Id"]))
            variants = []
            for field, value in (("Id", "c" * 64), ("Image", "sha256:" + "c" * 64), ("Name", "/unrelated")):
                changed = copy.deepcopy(item)
                changed[field] = value
                variants.append(changed)
            changed = copy.deepcopy(item)
            changed["Config"]["Labels"][remote_fixture.OWNER] = "another owner"
            variants.append(changed)
            for changed in variants:
                with self.subTest(changed=changed), self.assertRaises(ValueError):
                    remote_fixture.validate_container(changed, fixture.owner, fixture.name, item["Image"], item["Id"])

    def test_stop_never_removes_a_container_with_foreign_ownership(self):
        with tempfile.TemporaryDirectory() as root:
            fixture = self.fixture(root)
            item = self.metadata(fixture)
            fixture.state["image"] = item["Image"]
            fixture.state["container"] = item["Id"]
            item["Config"]["Labels"][remote_fixture.OWNER] = "another owner"
            with patch.object(remote_fixture, "inspect_container", return_value=item), \
                    patch.object(remote_fixture, "engine") as engine:
                with self.assertRaisesRegex(ValueError, "ownership"):
                    fixture.stop()
                engine.assert_not_called()

    def test_os_lock_is_exclusive_and_released_after_an_exception(self):
        with tempfile.TemporaryDirectory() as root:
            first = self.fixture(root)
            with self.assertRaisesRegex(RuntimeError, "deliberate"):
                with first:
                    second = remote_fixture.Fixture(first.directory, Path(sys.executable), create=False)
                    with self.assertRaisesRegex(RuntimeError, "Another process"):
                        second.__enter__()
                    raise RuntimeError("deliberate")
            with remote_fixture.Fixture(first.directory, Path(sys.executable), create=False) as reopened:
                self.assertEqual(first.owner, reopened.owner)
                marker = json.loads((reopened.directory / "fixture.json").read_text(encoding="utf-8"))
                self.assertEqual(first.owner, marker["owner"])

    def test_a_hardlinked_identity_is_rejected_before_acl_changes(self):
        with tempfile.TemporaryDirectory() as root:
            fixture = self.fixture(root)
            external = Path(root) / "unrelated.key"
            external.write_text("retain unrelated key material", encoding="utf-8")
            os.link(external, fixture.directory / "client")
            (fixture.directory / "client.pub").write_text("ssh-ed25519 ZmFrZQ== fixture\n", encoding="ascii")
            with patch.object(remote_fixture.subprocess, "run") as run:
                with self.assertRaisesRegex(ValueError, "hard-linked"):
                    fixture.keys()
                run.assert_not_called()
            self.assertEqual("retain unrelated key material", external.read_text(encoding="utf-8"))

    def test_only_one_loopback_ssh_binding_is_accepted(self):
        with tempfile.TemporaryDirectory() as root:
            fixture = self.fixture(root)
            item = self.metadata(fixture)
            self.assertEqual(22022, remote_fixture.loopback_port(item))
            for address in ("0.0.0.0", "::", "192.0.2.10"):
                changed = copy.deepcopy(item)
                changed["NetworkSettings"]["Ports"]["22/tcp"][0]["HostIp"] = address
                with self.subTest(address=address), self.assertRaises(ValueError):
                    remote_fixture.loopback_port(changed)
            item["NetworkSettings"]["Ports"]["6817/tcp"] = [{"HostIp": "127.0.0.1", "HostPort": "6817"}]
            with self.assertRaises(ValueError):
                remote_fixture.loopback_port(item)

    def test_native_environment_isolates_the_owned_identity_without_changing_the_parent(self):
        with tempfile.TemporaryDirectory() as root, patch.dict(os.environ, {"SSH_AUTH_SOCK": "user-agent", "OPENKARYON_FIXTURE": "retain"}):
            first = remote_fixture.native_environment(Path(root))
            second = remote_fixture.native_environment(Path(root))
            self.assertEqual("user-agent", os.environ["SSH_AUTH_SOCK"])
            self.assertEqual("retain", first["OPENKARYON_FIXTURE"])
            self.assertEqual(Path(root), Path(first["SSH_AUTH_SOCK"]).parent)
            self.assertFalse(Path(first["SSH_AUTH_SOCK"]).exists())
            self.assertNotEqual(first["SSH_AUTH_SOCK"], second["SSH_AUTH_SOCK"])

    def test_native_wrapper_avoids_windows_batch_path_interpretation(self):
        profile = Path("owned & literal profile.json")
        command = remote_fixture.native_command(profile, True)
        self.assertIn("-PsshFixtureProfile=" + str(profile), command)
        if os.name == "nt":
            self.assertEqual("java.exe", Path(command[0]).name.lower())
            self.assertIn("org.gradle.wrapper.GradleWrapperMain", command)
            self.assertFalse(any(value.endswith(".bat") for value in command))
        else:
            self.assertEqual("sh", command[0])

    def test_native_checks_use_only_public_remote_classes_and_literal_profile_arguments(self):
        profile = Path("owned profile;literal.json")
        args = remote_fixture.native_arguments(profile, True)
        self.assertIn("-PsshFixtureProfile=" + str(profile), args)
        self.assertIn("--offline", args)
        self.assertNotIn("runIde", args)
        patterns = [args[index + 1] for index, value in enumerate(args) if value == "--tests"]
        self.assertEqual(6, len(patterns))
        self.assertTrue(all(value.startswith("org.openkaryon.karyoforge.") for value in patterns))
        self.assertIn("org.openkaryon.karyoforge.remote.*", patterns)


if __name__ == "__main__":
    unittest.main()
