#!/usr/bin/env python3
"""Own a loopback SSH/Python/R/Slurm fixture and run the public remote checks."""

from __future__ import annotations

import argparse
import csv
import json
import os
from pathlib import Path
import re
import shlex
import shutil
import subprocess
import sys
import time
import uuid

from tasks import ROOT, gradle_command

PURPOSE = "karyoforge-owned-local-ssh-fixture"
LABEL = "org.openkaryon.karyoforge.fixture"
OWNER = "org.openkaryon.karyoforge.fixture.owner"
RECIPE = ROOT / "tools/remote-runtime"
TERMINAL = {"COMPLETED", "CANCELLED", "FAILED", "TIMEOUT", "NODE_FAIL", "OUT_OF_MEMORY",
            "PREEMPTED", "BOOT_FAIL", "DEADLINE", "REVOKED"}


def owned_file(path: Path):
    if (path.resolve() != path.absolute() or path.is_symlink() or
            (path.exists() and (not path.is_file() or path.stat().st_nlink != 1))):
        raise ValueError("Symbolic, directory or hard-linked fixture files cannot be reused.")


def checked(argv: list[str], *, timeout: int = 60, data: bytes | None = None,
            success: bool = True) -> subprocess.CompletedProcess:
    result = subprocess.run(argv, input=data, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=timeout)
    if success and result.returncode:
        raise RuntimeError(f"{Path(argv[0]).name} failed (exit {result.returncode}): "
                           + result.stderr.decode("utf-8", errors="replace")[-4096:])
    return result


def engine(*args: str, success: bool = True) -> subprocess.CompletedProcess:
    return checked(["docker", *args], timeout=120, success=success)


def inspect_container(name: str) -> dict | None:
    result = engine("container", "inspect", name, success=False)
    if result.returncode:
        error = result.stderr.decode("utf-8", errors="replace")
        if re.search(r"No such (?:object|container):\s*" + re.escape(name) + r"(?:\s|$)", error):
            return None
        raise RuntimeError("Cannot inspect the owned fixture: " + error[-4096:])
    entries = json.loads(result.stdout)
    if len(entries) != 1:
        raise ValueError("Docker did not identify exactly one fixture container.")
    return entries[0]


def validate_container(item: dict, owner: str, name: str, image: str, identity: str = "") -> str:
    cid = item.get("Id", "")
    labels = item.get("Config", {}).get("Labels", {}) or {}
    if (not re.fullmatch(r"[a-f0-9]{64}", cid) or item.get("Name") != "/" + name or
            labels.get(LABEL) != "remote" or labels.get(OWNER) != owner or item.get("Image") != image or
            (identity and cid != identity)):
        raise ValueError("The fixture container identity or ownership differs; no change was made.")
    return cid


def loopback_port(item: dict) -> int:
    bindings = item.get("NetworkSettings", {}).get("Ports", {})
    if set(bindings) != {"22/tcp"}:
        raise ValueError("The fixture must publish only SSH.")
    endpoints = bindings["22/tcp"]
    if (not isinstance(endpoints, list) or len(endpoints) != 1 or
            endpoints[0].get("HostIp") != "127.0.0.1" or
            not re.fullmatch(r"[0-9]{1,5}", endpoints[0].get("HostPort", ""))):
        raise ValueError("The fixture SSH port must be published exclusively on loopback.")
    port = int(endpoints[0]["HostPort"])
    if not 1 <= port <= 65535:
        raise ValueError("Invalid fixture port.")
    return port


def native_arguments(profile: Path, offline: bool) -> list[str]:
    selected = [
        "org.openkaryon.karyoforge.remote.*",
        "org.openkaryon.karyoforge.run.Slurm*",
        "org.openkaryon.karyoforge.run.SshRunConfigurationTest",
        "org.openkaryon.karyoforge.run.SshRuntimeIntegrationTest",
        "org.openkaryon.karyoforge.run.RemoteRequestProcessTest",
        "org.openkaryon.karyoforge.run.EnvironmentVariablesEditorTest",
    ]
    args = ["test"]
    for pattern in selected:
        args.extend(("--tests", pattern))
    args.append("-PsshFixtureProfile=" + str(profile))
    if offline:
        args.append("--offline")
    return args


def native_environment(directory: Path) -> dict[str, str]:
    environment = os.environ.copy()
    # These tests use an owned key; never query the user's agent or its prompts.
    environment["SSH_AUTH_SOCK"] = str(directory / ("unused-agent-" + uuid.uuid4().hex))
    return environment


def native_command(profile: Path, offline: bool) -> list[str]:
    command = gradle_command(ROOT, native_arguments(profile, offline))
    if os.name != "nt":
        return command
    java_home = os.environ.get("JAVA_HOME", "")
    candidate = str(Path(java_home) / "bin/java.exe") if java_home else shutil.which("java")
    if not candidate or not Path(candidate).is_file():
        raise ValueError("Install a JDK or set JAVA_HOME before running native checks.")
    # A direct Java argv keeps Windows batch metacharacters in paths literal.
    return [str(Path(candidate).resolve()), "-classpath", str(ROOT / "gradle/wrapper/gradle-wrapper.jar"),
            "org.gradle.wrapper.GradleWrapperMain", *command[1:]]


class Fixture:
    def __init__(self, directory: Path, executable: Path, *, create: bool):
        self.directory = directory.absolute()
        if self.directory.is_relative_to(ROOT) and not self.directory.is_relative_to(ROOT / ".intellijPlatform"):
            raise ValueError("Keep fixture material under ignored .intellijPlatform or outside the checkout.")
        if (self.directory.resolve() != self.directory or
                any(ord(c) < 32 for c in str(self.directory)) or "," in str(self.directory)):
            raise ValueError("Choose an unlinked fixture directory without control characters or commas.")
        if not self.directory.exists():
            if not create:
                raise ValueError("No owned fixture directory exists.")
            self.directory.mkdir(parents=True)
        marker = self.directory / "fixture.json"
        owned_file(marker)
        if not marker.exists():
            if not create or any(self.directory.iterdir()):
                raise ValueError("Refusing to repurpose an unrecognized fixture directory.")
            self.state = {"purpose": PURPOSE, "owner": str(uuid.uuid4()), "image": "", "container": ""}
            with marker.open("x", encoding="utf-8") as stream:
                json.dump(self.state, stream, indent=2)
        self.state = json.loads(marker.read_text(encoding="utf-8-sig"))
        if (self.state.get("purpose") != PURPOSE or
                str(uuid.UUID(self.state.get("owner", ""))) != self.state.get("owner")):
            raise ValueError("The fixture directory owner is invalid.")
        self.owner = self.state["owner"]
        self.name = "karyoforge-remote-" + self.owner[:12]
        self.tag = "karyoforge-remote-fixture:" + self.owner[:12]
        self.executable = executable
        self.profile_file = self.directory / "profile.json"
        self.lock = None

    def save(self):
        target = self.directory / "fixture.json"
        owned_file(target)
        temporary = self.directory / ("state-" + uuid.uuid4().hex + ".tmp")
        with temporary.open("x", encoding="utf-8") as stream:
            json.dump(self.state, stream, indent=2)
        temporary.replace(target)

    def __enter__(self):
        lock = self.directory / "fixture.lock"
        owned_file(lock)
        self.lock = lock.open("a+b")
        self.lock.seek(0, os.SEEK_END)
        if self.lock.tell() == 0:
            self.lock.write(b"0")
            self.lock.flush()
        self.lock.seek(0)
        try:
            if os.name == "nt":
                import msvcrt
                msvcrt.locking(self.lock.fileno(), msvcrt.LK_NBLCK, 1)
            else:
                import fcntl
                fcntl.flock(self.lock.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError as error:
            self.lock.close()
            self.lock = None
            raise RuntimeError("Another process is operating this fixture.") from error
        try:
            current = json.loads((self.directory / "fixture.json").read_text(encoding="utf-8-sig"))
            if current.get("purpose") != PURPOSE or current.get("owner") != self.owner:
                raise ValueError("The fixture directory owner changed before locking.")
            self.state = current
        except BaseException:
            self.lock.close()
            self.lock = None
            raise
        return self

    def __exit__(self, *_):
        if self.lock is not None:
            self.lock.close()

    def owned(self) -> dict | None:
        item = inspect_container(self.name)
        if item is not None:
            validate_container(item, self.owner, self.name, self.state["image"], self.state["container"])
        elif self.state["container"]:
            self.state["container"] = ""
            self.save()
        return item

    def build(self):
        if self.owned() is not None:
            raise ValueError("Stop the existing fixture before rebuilding its image.")
        print("Building the isolated SSH/Python/R/Slurm fixture", flush=True)
        iid = self.directory / ("image-" + uuid.uuid4().hex + ".txt")
        try:
            subprocess.run(["docker", "build", "--progress=plain", "--iidfile", str(iid), "--tag", self.tag,
                            "--label", OWNER + "=" + self.owner, str(RECIPE)], check=True, timeout=900)
            image = iid.read_text(encoding="ascii").strip()
            if not re.fullmatch(r"sha256:[a-f0-9]{64}", image):
                raise ValueError("Docker did not return an immutable fixture image ID.")
            metadata = json.loads(engine("image", "inspect", image).stdout)[0]
            labels = metadata.get("Config", {}).get("Labels", {}) or {}
            if labels.get(LABEL) != "remote" or labels.get(OWNER) != self.owner:
                raise ValueError("The built image has different ownership labels.")
            if self.state["container"] and image != self.state["image"]:
                raise ValueError("Stop the existing fixture before changing its image.")
            self.state["image"] = image
            self.save()
        finally:
            iid.unlink(missing_ok=True)

    def keys(self):
        key = self.directory / "client"
        public = self.directory / "client.pub"
        for path in (key, public):
            owned_file(path)
        if not key.exists():
            if public.exists():
                raise ValueError("A public key without its owned identity cannot be reused.")
            keygen = self.executable.with_name("ssh-keygen.exe" if os.name == "nt" else "ssh-keygen")
            checked([str(keygen), "-q", "-t", "ed25519", "-N", "", "-C", "karyoforge-owned-fixture", "-f", str(key)])
        if not public.is_file():
            raise ValueError("The fixture public key is missing.")
        if os.name == "nt":
            result = checked(["whoami", "/user", "/fo", "csv", "/nh"])
            sid = next(csv.reader([result.stdout.decode("utf-8", errors="replace").strip()]))[1]
            if not re.fullmatch(r"S-[0-9-]+", sid):
                raise ValueError("Cannot identify the current account for the fixture key ACL.")
            checked(["icacls", str(key), "/inheritance:r", "/grant:r", "*" + sid + ":(F)"])
        else:
            key.chmod(0o600)
        return key, public

    def start(self) -> bool:
        if not re.fullmatch(r"sha256:[a-f0-9]{64}", self.state["image"]):
            raise ValueError("Build the owned fixture image before starting it.")
        key, public = self.keys()
        item = self.owned()
        created = item is None
        if item is None:
            result = engine("run", "--detach", "--init", "--pull=never", "--hostname", "karyoforge-remote",
                            "--name", self.name, "--label", LABEL + "=remote", "--label", OWNER + "=" + self.owner,
                            "--env", "KARYOFORGE_FIXTURE_OWNER=" + self.owner, "--publish", "127.0.0.1::22",
                            "--mount", "type=bind,source=" + str(public) + ",target=/run/karyoforge-remote/client.pub,readonly",
                            self.state["image"])
            cid = result.stdout.decode("ascii").strip()
            if not re.fullmatch(r"[a-f0-9]{64}", cid):
                raise ValueError("Docker did not return an owned container ID.")
            self.state["container"] = cid
            self.save()
        elif not item["State"]["Running"]:
            raise ValueError("The owned fixture is stopped; remove it with the stop action before starting again.")
        deadline = time.monotonic() + 60
        while time.monotonic() < deadline:
            item = self.owned()
            if item is None or not item["State"]["Running"]:
                logs = engine("logs", "--tail", "30", self.state["container"], success=False)
                raise RuntimeError("The fixture stopped before readiness:\n" + logs.stdout.decode("utf-8", errors="replace"))
            ready = engine("exec", item["Id"], "cat", "/run/karyoforge-remote-ready", success=False)
            if ready.returncode == 0 and ready.stdout.decode("ascii").strip() == self.owner:
                break
            time.sleep(0.25)
        else:
            raise RuntimeError("The owned fixture did not become ready within one minute.")
        port = loopback_port(item)
        host = engine("exec", item["Id"], "cat", "/etc/ssh/ssh_host_ed25519_key.pub").stdout.decode("ascii").split()
        if len(host) < 2 or not re.fullmatch(r"ssh-ed25519 [A-Za-z0-9+/=]+", " ".join(host[:2])):
            raise ValueError("The owned fixture returned an invalid host public key.")
        known = self.directory / "known_hosts"
        owned_file(known)
        owned_file(self.profile_file)
        known.write_text(f"[127.0.0.1]:{port} {' '.join(host[:2])}\n", encoding="ascii")
        profile = {"purpose": PURPOSE, "owner": self.owner, "host": "127.0.0.1", "port": port, "user": "fixture",
                   "executable": str(self.executable), "identity": str(key), "knownHosts": str(known),
                   "remoteOwner": self.owner, "remoteRoot": "/work/karyoforge-fixture-" + self.owner,
                   "container": item["Id"], "image": self.state["image"]}
        self.profile_file.write_text(json.dumps(profile, indent=2), encoding="utf-8")
        print("Owned loopback fixture profile: " + str(self.profile_file), flush=True)
        return created

    def ssh(self, script: str, *, known: Path | None = None, success: bool = True):
        item = self.owned()
        if item is None or not item["State"]["Running"]:
            raise ValueError("Start the owned fixture before issuing a request.")
        profile = json.loads(self.profile_file.read_text(encoding="utf-8"))
        if profile["owner"] != self.owner or profile["container"] != item["Id"] or profile["port"] != loopback_port(item):
            raise ValueError("The fixture profile does not match the owned container.")
        trust = (known or Path(profile["knownHosts"])).as_posix().replace("\\", "\\\\").replace('"', '\\"')
        argv = [str(self.executable), "-T", "-F", "none", "-o", "BatchMode=yes", "-o", "StrictHostKeyChecking=yes",
                "-o", "IdentitiesOnly=yes", "-o", "IdentityAgent=none", "-o", "ConnectTimeout=10", "-o", "ControlPath=none",
                "-o", "GlobalKnownHostsFile=none", "-o", 'UserKnownHostsFile="' + trust + '"',
                "-p", str(profile["port"]), "-l", "fixture", "-i", profile["identity"], "--", "127.0.0.1", "/bin/sh -s"]
        return checked(argv, timeout=40, data=script.encode("utf-8"), success=success)

    def stop(self):
        item = self.owned()
        if item is None:
            print("The owned fixture is already absent.", flush=True)
            return
        engine("rm", "--force", item["Id"])
        if inspect_container(self.name) is not None:
            raise RuntimeError("The owned fixture removal could not be confirmed.")
        self.state["container"] = ""
        self.save()
        print("Removed only the owned remote fixture container.", flush=True)

    def smoke(self):
        versions = self.ssh("set -eu\npython3 --version\nRscript --version 2>&1\n/usr/sbin/slurmctld -V\n").stdout.decode("utf-8")
        if not all(word in versions for word in ("Python", "Rscript", "slurm")):
            raise ValueError("The fixture is missing an expected runtime.")
        print(versions.strip(), flush=True)
        wrong = self.directory / "wrong_hosts"
        owned_file(wrong)
        key = " ".join((self.directory / "client.pub").read_text(encoding="ascii").split()[:2])
        profile = json.loads(self.profile_file.read_text(encoding="utf-8"))
        wrong.write_text(f"[127.0.0.1]:{profile['port']} {key}\n", encoding="ascii")
        rejected = self.ssh("printf 'must-not-run\\n'\n", known=wrong, success=False)
        if (rejected.returncode == 0 or b"must-not-run" in rejected.stdout or
                b"host key verification failed" not in rejected.stderr.lower()):
            raise ValueError("OpenSSH accepted the wrong pinned host key.")
        root = profile["remoteRoot"] + "/smoke-" + uuid.uuid4().hex
        self.ssh("set -eu\nmkdir -m 700 -- " + shlex.quote(root) + "\n")
        jobs: list[tuple[str, str]] = []

        def submit(program: str):
            token = "karyoforge-fixture:" + str(uuid.uuid4())
            args = ["sbatch", "--parsable", "--partition=compute", "--cpus-per-task=1", "--time=00:01:00",
                    "--job-name=owned-fixture-check", "--comment=" + token, "--chdir=" + root,
                    "--output=" + root + "/%j.out", "--error=" + root + "/%j.err", "--wrap=" + program]
            result = self.ssh("exec " + shlex.join(args) + "\n").stdout.decode("ascii").strip()
            if not re.fullmatch(r"[1-9][0-9]*", result):
                raise ValueError("The fixture did not return one parsable scheduler job ID.")
            jobs.append((result, token))
            return result, token

        def status(job):
            jid, token = job
            args = ["squeue", "--states=all", "--noheader", "--jobs=" + jid,
                    "--Format=JobID:0|,State:0|,Comment:0|,exit_code:0"]
            text = self.ssh("exec " + shlex.join(args) + "\n").stdout.decode("utf-8").strip()
            fields = text.split("|")
            if len(fields) != 4 or fields[0].strip() != jid or fields[2].strip() != token:
                raise ValueError("Cannot identify the scheduler smoke job; no cancellation was sent.")
            return fields[1].strip(), int(fields[3].strip())

        def await_state(job, expected):
            deadline = time.monotonic() + 25
            while time.monotonic() < deadline:
                state, raw = status(job)
                if state in expected:
                    return state, raw
                if state in TERMINAL:
                    raise ValueError("The scheduler smoke job ended unexpectedly: " + state)
                time.sleep(0.25)
            raise RuntimeError("The real scheduler did not reach the expected state.")

        def cancel(job):
            if status(job)[0] not in TERMINAL:
                self.ssh("exec scancel " + job[0] + "\n")
            await_state(job, TERMINAL)

        try:
            completed = submit("python3 -u -c " + shlex.quote("import sys;print('owned Slurm stdout');print('owned Slurm stderr',file=sys.stderr);sys.exit(7)"))
            state, raw = await_state(completed, TERMINAL)
            if state != "FAILED" or raw != 7 << 8:
                raise ValueError("The controller did not preserve the real exit status 7.")
            out = self.ssh("cat -- " + shlex.quote(root + "/" + completed[0] + ".out") + "\n").stdout
            err = self.ssh("cat -- " + shlex.quote(root + "/" + completed[0] + ".err") + "\n").stdout
            if b"owned Slurm stdout" not in out or b"owned Slurm stderr" not in err:
                raise ValueError("The real scheduler did not retain separate stdout/stderr logs.")
            independent = submit("sleep 50")
            cancelled = submit("sleep 50")
            await_state(independent, {"RUNNING"})
            await_state(cancelled, {"RUNNING"})
            cancel(cancelled)
            if status(independent)[0] != "RUNNING":
                raise ValueError("An independent scheduler job did not remain active.")
            evidence = {"versions": versions.splitlines(), "exitSeven": True, "separateLogs": True,
                        "cancelledOnlySelectedJob": True, "wrongPinnedKeyRejected": True, "jobs": [j[0] for j in jobs]}
            evidence_file = self.directory / "smoke.json"
            owned_file(evidence_file)
            evidence_file.write_text(json.dumps(evidence, indent=2), encoding="utf-8")
            print("Real Slurm exit, logs, scoped cancellation and OpenSSH trust checks passed.", flush=True)
        finally:
            for job in jobs:
                cancel(job)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--action", choices=("build", "start", "stop", "status", "smoke", "test"), default="test")
    parser.add_argument("--directory", type=Path)
    parser.add_argument("--openssh", default="")
    parser.add_argument("--offline-gradle", action="store_true")
    args = parser.parse_args()
    found = args.openssh or shutil.which("ssh")
    executable = Path(found or "ssh").resolve()
    if args.action in {"start", "smoke", "test"} and (
            not executable.is_file() or executable.name.lower() not in {"ssh", "ssh.exe"}):
        raise ValueError("Choose an installed native OpenSSH executable.")
    directory = args.directory or (ROOT / ".intellijPlatform" /
                                  ("remote-fixture-tests/" + uuid.uuid4().hex if args.action == "test" else "remote-fixture"))
    with Fixture(directory, executable, create=args.action in {"build", "start", "test"}) as fixture:
        if args.action == "build":
            fixture.build()
        elif args.action == "start":
            fixture.start()
        elif args.action == "stop":
            fixture.stop()
        elif args.action == "status":
            item = fixture.owned()
            print(json.dumps({"owned": item is not None, "running": bool(item and item["State"]["Running"]),
                              "profile": str(fixture.profile_file)}, indent=2))
        elif args.action == "smoke":
            fixture.smoke()
        else:
            existed = fixture.owned() is not None
            try:
                if not fixture.state["image"]:
                    fixture.build()
                fixture.start()
                fixture.smoke()
                command = native_command(fixture.profile_file, args.offline_gradle)
                return subprocess.run(command, cwd=ROOT, check=False, env=native_environment(fixture.directory)).returncode
            finally:
                if not existed:
                    fixture.stop()
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (ValueError, RuntimeError, OSError, subprocess.SubprocessError) as error:
        print("Remote fixture failed: " + str(error), file=sys.stderr)
        raise SystemExit(1)
