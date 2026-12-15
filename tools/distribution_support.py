#!/usr/bin/env python3
"""Shared archive, checksum and provenance helpers for standalone distributions."""

from __future__ import annotations

import hashlib
import json
from pathlib import Path, PurePosixPath
import shutil
import stat
import subprocess
import urllib.request
from zipfile import ZipFile


MARKER = "karyoforge-distribution.json"
PUBLIC_ID = "org.openkaryon.karyoforge"


def sha256(path: Path) -> str:
    with path.open("rb") as stream:
        digest = hashlib.sha256()
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
        return digest.hexdigest()


def install_python_runtime(app: Path, runtime: Path) -> None:
    """Replace only the pinned PythonCore library inside an extracted stage."""
    target = app / "plugins/python-ce/lib/python-ce.jar"
    if target.is_symlink() or sha256(target) != "134a18a12a3860a1395dcf327667220743e6c9e8f3fa50c6604884797c93070c":
        raise ValueError("Unexpected staged PythonCore archive")
    if sha256(runtime) != "defca1512e21cec45509252036f8d6577e55fbbe5dbfd4ac5515f9615f1ce8a0":
        raise ValueError("Unexpected generated PythonCore archive")
    shutil.copyfile(runtime, target)


def write_json(path: Path, data) -> None:
    path.write_text(json.dumps(data, indent=2, sort_keys=True) + "\n", encoding="utf-8")


def artifact(spec: dict, cache: Path, candidates=()) -> Path:
    for path in (cache / spec["name"], *map(Path, candidates)):
        if path.is_file() and sha256(path) == spec["sha256"]:
            print(f"Verified cached input: {spec['name']}", flush=True)
            return path
    cache.mkdir(parents=True, exist_ok=True)
    destination = cache / spec["name"]
    partial = destination.with_suffix(destination.suffix + ".part")
    print(f"Downloading pinned input: {spec['name']}", flush=True)
    request = urllib.request.Request(spec["url"], headers={"User-Agent": "KaryoForge-build/0.1"})
    with urllib.request.urlopen(request, timeout=90) as response, partial.open("wb") as output:
        shutil.copyfileobj(response, output, 1024 * 1024)
    if sha256(partial) != spec["sha256"]:
        raise ValueError(f"Checksum mismatch: {spec['name']}; downloaded file was not executed")
    partial.replace(destination)
    return destination


def archive_path(name: str) -> PurePosixPath:
    path = PurePosixPath(name)
    if (not name or not path.parts or "\\" in name or path.is_absolute() or ".." in path.parts
            or any(":" in part or part.endswith((" ", ".")) for part in path.parts)):
        raise ValueError(f"Unsafe archive path: {name}")
    return path


def extract_zip(archive: Path, destination: Path, include=lambda path: True, *, executable_modes=False) -> None:
    destination = destination.resolve()
    with ZipFile(archive) as source:
        entries = []
        for entry in source.infolist():
            relative = archive_path(entry.filename)
            mode = entry.external_attr >> 16
            if stat.S_ISLNK(mode):
                raise ValueError(f"Archive symlink requires review: {entry.filename}")
            if not include(relative):
                continue
            target = destination.joinpath(*relative.parts)
            if not target.resolve().is_relative_to(destination):
                raise ValueError("Archive entry escapes its destination")
            entries.append((entry, target, mode))
        for entry, target, mode in entries:
            if entry.is_dir():
                target.mkdir(parents=True, exist_ok=True)
            else:
                target.parent.mkdir(parents=True, exist_ok=True)
                with source.open(entry) as stream, target.open("wb") as output:
                    shutil.copyfileobj(stream, output, 1024 * 1024)
                if executable_modes:
                    target.chmod(0o755 if mode & 0o111 else 0o644)


def run(command, **kwargs) -> None:
    subprocess.run(list(map(str, command)), check=True, **kwargs)


def checksum(path: Path) -> None:
    path.with_name(path.name + ".sha256").write_text(sha256(path) + "  " + path.name + "\n", encoding="ascii")
