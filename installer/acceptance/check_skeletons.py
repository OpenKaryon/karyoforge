"""Exercise the packaged Python helper with a fresh, disposable SDK output."""

import hashlib
import json
from pathlib import Path
import subprocess
import sys
import tempfile


def check(helper: Path, root: Path) -> None:
    output = root / "sdk"
    output.mkdir()
    args = [sys.executable, "-B", str(helper), "-d", str(output), "--builtins-only"]
    expected = (set(sys.builtin_module_names) | {"builtins"}) - {"__main__"}

    def results(log: Path, names: set[str]) -> dict[str, str]:
        data = log.read_text(encoding="utf-8", errors="replace")
        records = [json.loads(line) for line in data.splitlines() if line.startswith("{") and '"generation_status"' in line]
        statuses = {record["module_name"]: record["generation_status"] for record in records}
        if len(records) != len(names) or statuses.keys() != names or "FAILED" in statuses.values() or "Traceback (" in data:
            raise RuntimeError(f"Unexpected generation results in {log.name}: {statuses}\n{data[-1000:]}")
        return statuses

    logs = [root / "first.log", root / "second.log"]
    with logs[0].open("wb") as first, logs[1].open("wb") as second:
        jobs = []
        try:
            for stream in (first, second):
                jobs.append(subprocess.Popen(args, cwd=root, stdout=stream, stderr=subprocess.STDOUT))
            for job in jobs:
                if job.wait(timeout=360):
                    raise RuntimeError("Skeleton worker failed")
        finally:
            for job in jobs:
                if job.poll() is None:
                    job.kill()
                    job.wait()
    runs = [results(log, expected) for log in logs]
    if not any(set(run.values()) == {"UP_TO_DATE"} for run in runs):
        raise RuntimeError("Concurrent writer did not reuse the completed SDK")
    for name in expected:
        path = output / (name + ".py")
        if not path.exists():
            path = output / name / "__init__.py"
        body, marker, digest = path.read_bytes().replace(b"\r\n", b"\n").rpartition(b"# KaryoForge SHA256 ")
        if not marker or hashlib.sha256(body).hexdigest() != digest.decode("ascii").strip():
            raise RuntimeError(f"Corrupt generated file for {name}")

    # time is built into CPython on both supported platforms.
    stub = output / "time.py"
    good = stub.read_bytes()
    for broken in (None, b"", b"\xff", b"\n".join(good.splitlines()[:4]) + b"\n", good[:len(good) // 2]):
        if broken is None:
            stub.unlink()
        else:
            stub.write_bytes(broken)
        log = root / "repair.log"
        with log.open("wb") as stream:
            subprocess.run([*args, "--name-pattern", "time"], cwd=root, stdout=stream,
                           stderr=subprocess.STDOUT, timeout=60, check=True)
        if results(log, {"time"})["time"] != "COPIED" or stub.read_bytes() != good:
            raise RuntimeError("The SDK did not recover its original time stub")
    print(f"PASS: {len(expected)} built-ins, two concurrent writers, five successful repairs")


if __name__ == "__main__":
    helper = Path(sys.argv[1]).resolve() / "plugins/python-ce/helpers/generator3/__main__.py"
    with tempfile.TemporaryDirectory(prefix="forge-stubs-") as temp:
        check(helper, Path(temp))
