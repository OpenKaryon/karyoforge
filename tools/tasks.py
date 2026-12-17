#!/usr/bin/env python3
"""Portable Make targets with explicit prerequisites and controlled dispatch."""

from __future__ import annotations

import argparse
import ast
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parents[1]
NAMESPACE = "org.openkaryon.karyoforge"
WRAPPER_SHA256 = "76805e32c009c0cf0dd5d206bddc9fb22ea42e84db904b764f3047de095493f3"
IGNORED = {".git", ".idea", ".gradle", ".intellijPlatform", ".venv",
           "__pycache__", "build", "out", "work", "outputs"}
HELP = """KaryoForge local commands:
  make lint                     Python syntax, documentation links and text checks
  make test                     Audit/development-tool unit tests
  make audit                    Inventory integrity and public namespace policy
  make check                    Lint, tool tests and public audit
  make audit-reference REFERENCE_DIR="/path/to/reference-ide"
                                Regenerate the namespace-projected reference audit
  make audit-reference-check REFERENCE_DIR="/path/to/reference-ide"
                                Check reference drift without rewriting the report
  make build                    Gradle buildPlugin and verifyPluginStructure
  make verify                   Strict Gradle plugin compatibility verification
  make gui-bundle               Compile and bundle the VM-only GUI suite; no local GUI launch
  make test-gui                 Run on explicit KARYOFORGE_UI_HOST/USER/KEY VM settings
  make test-ide                 Gradle IDE integration tests
  make remote-runtime ACTION=build|start|status|smoke|stop
                                Own one loopback SSH/Python/R/Slurm test fixture
  make test-remote              Build a disposable real scheduler and run native remote checks
  make test-database SQLITE_DRIVER="/path/to/sqlite-jdbc.jar"
                                Real SQLite tests with an explicit local JAR
  make test-postgresql POSTGRES_DRIVER="/path/to/postgresql.jar"
                                Real PostgreSQL tests in an owned loopback Docker container
  make test-mysql MYSQL_DRIVER="/path/to/mysql-connector-j.jar"
                                Real MySQL tests in an owned loopback Docker container
  make test-mariadb MARIADB_DRIVER="/path/to/mariadb-java-client.jar"
                                Real MariaDB tests in an owned loopback Docker container
  make test-duckdb DUCKDB_DRIVER="/path/to/duckdb_jdbc.jar"
                                Real DuckDB tests with a verified local driver and owned files
  make test-clickhouse CLICKHOUSE_DRIVER="/path/to/clickhouse-jdbc-all.jar"
                                Real SELECT-only ClickHouse tests in an owned loopback container
  make test-python PYTHON_EXECUTABLE="/path/to/python"
                                Native script, selected unittest/pytest and debugger checks
  make notebook-fixtures        Prepare SHA-256-locked offline Windows notebook wheels
  make notebook-runtime PYTHON_EXECUTABLE="/path/to/base-python"
                                Create an owned Windows x64 CPython 3.14 notebook test environment
  make test-notebook PYTHON_EXECUTABLE="/path/to/notebook-python"
                                Native notebook model, editing, input and local-kernel checks
  make branding                 Build the resource-only product branding JAR
  make test-branding            Check native product identity, splash and SVG scaling
  make run                      Launch a separate development IDE profile
  make dist-windows             Assemble the standalone Windows x64 IDE
  make zip-windows              Create a portable Windows x64 ZIP
  make verify-dist-windows      Headless startup check of the standalone IDE
  make package-windows          Build the per-user Windows x64 installer EXE
  make package-linux            Build the standalone Debian package
  make verify-dist-linux        Verify and launch an extracted Debian package headlessly

Set PYTHON to the desired Python executable. IDE targets require their checked-in
build definition and wrapper; missing prerequisites fail. Windows packaging
obtains its pinned portable build tools. Linux packaging uses dpkg-deb.
No target commits or pushes changes. Gradle may resolve declared dependencies.
"""


def source_files(root: Path):
    for folder, directories, filenames in os.walk(root, followlinks=False):
        directories[:] = sorted(name for name in directories if name not in IGNORED)
        for name in sorted(filenames):
            path = Path(folder) / name
            if path.is_symlink():
                raise ValueError(f"Source symlink requires review: {path.relative_to(root)}")
            yield path


def lint(root: Path) -> None:
    checked = 0
    for path in source_files(root):
        if path.suffix not in {".py", ".md", ".json", ".java", ".kt", ".kts", ".xml", ".properties"} and path.name not in {
                "Makefile", "NOTICE", ".gitattributes", ".gitignore"}:
            continue
        text = path.read_text(encoding="utf-8-sig")
        label = path.relative_to(root)
        if any(line.endswith((" ", "\t")) for line in text.splitlines()):
            raise ValueError(f"Trailing whitespace: {label}")
        if not text.endswith("\n"):
            raise ValueError(f"Missing final newline: {label}")
        if path.suffix == ".py":
            ast.parse(text, filename=str(label))
        if path.suffix == ".json":
            json.loads(text)
        if path.suffix == ".xml":
            ET.fromstring(text)
        if path.suffix == ".md":
            if re.search(r"\b(?:[PB]\d+(?:\.\d+)?|C[1-4](?:-C?[1-4])?)\b", text):
                raise ValueError(f"Delivery-stage code in documentation: {label}")
            if "PLAN" in path.stem.upper() or "ROADMAP" in path.stem.upper():
                raise ValueError(f"Delivery plans belong outside product documentation: {label}")
            for destination in re.findall(r"\[[^\]]+\]\(([^)]+)\)", text):
                if destination.startswith(("https://", "http://", "#", "mailto:")):
                    continue
                target = (path.parent / destination.split("#", 1)[0]).resolve()
                if not target.is_relative_to(root.resolve()) or not target.is_file():
                    raise ValueError(f"Invalid local documentation link: {label}: {destination}")
        checked += 1
    print(f"Lint passed for {checked} source/documentation files.")


def audit(root: Path) -> None:
    path = root / "docs/audit/reference-inventory.json"
    report = json.loads(path.read_text(encoding="utf-8"))
    if report.get("schemaVersion") != 2:
        raise ValueError("Unsupported audit inventory schema")
    projection = report.get("identifierProjection", {})
    if projection.get("publicNamespace") != NAMESPACE:
        raise ValueError("Inventory must disclose its public namespace projection")
    identities = set()
    for row in report["registrations"]:
        identity = tuple(row[key] for key in ("descriptor", "namespace", "kind", "identity")) + (
            json.dumps(row.get("attributes", {}), sort_keys=True),)
        if identity in identities or not all(row.get(key) for key in ("owner", "policy", "rule")):
            raise ValueError("Duplicate or unclassified inventory registration")
        identities.add(identity)
    for row in report["sourceFingerprints"]:
        relative = row["path"]
        if (relative.startswith(("/", "\\")) or ".." in Path(relative).parts
                or ":" in relative or not re.fullmatch(r"[0-9a-f]{64}", row["sha256"])):
            raise ValueError("Invalid reference fingerprint")
    descriptor = root / "src/main/resources/META-INF/plugin.xml"
    if descriptor.is_file():
        plugin = ET.fromstring(descriptor.read_text(encoding="utf-8"))
        if plugin.findtext("id") != NAMESPACE or plugin.findtext("vendor") != "OpenKaryon":
            raise ValueError("Public plugin identity or vendor does not match project conventions")
        verify_wrapper(root)
    for path in source_files(root):
        if path.suffix not in {".py", ".md", ".json", ".java", ".kt", ".xml", ".kts"}:
            continue
        text = path.read_text(encoding="utf-8-sig")
        if re.search(r"\bru\.[\w.]*openkaryon\b|ru/[\w/]*openkaryon/", text):
            raise ValueError(f"Unprojected project namespace: {path.relative_to(root)}")
        if path.suffix in {".java", ".kt"}:
            package = re.search(r"^package\s+([\w.]+)", text, re.M)
            # This package-private helper is injected into the pinned PythonCore
            # jar alongside PythonSdkUpdater. No other sources share its package.
            if path.relative_to(root).as_posix() == "installer/compatibility/LocalStubRoots.java":
                if (not package or package[1] != "com.jetbrains.python.sdk"
                        or not re.search(r"^final class LocalStubRoots\s*\{", text, re.M)):
                    raise ValueError("Unexpected PythonCore compatibility helper")
                continue
            if package and not (package[1] == NAMESPACE or package[1].startswith(NAMESPACE + ".")):
                raise ValueError(f"Unexpected project package: {path.relative_to(root)}")
    print(f"Public audit passed: {len(identities)} classified registrations; namespace {NAMESPACE}.")


def verify_wrapper(root: Path) -> None:
    wrapper = root / "gradle/wrapper/gradle-wrapper.jar"
    if not wrapper.is_file() or hashlib.sha256(wrapper.read_bytes()).hexdigest() != WRAPPER_SHA256:
        raise ValueError("Gradle wrapper JAR does not match the verified official Gradle 9.1.0 artifact")


def gradle_command(root: Path, tasks: list[str]) -> list[str]:
    wrapper = root / ("gradlew.bat" if os.name == "nt" else "gradlew")
    required = [root / "build.gradle.kts", root / "settings.gradle.kts", wrapper,
                root / "gradle/wrapper/gradle-wrapper.jar",
                root / "gradle/wrapper/gradle-wrapper.properties"]
    missing = [path.relative_to(root).as_posix() for path in required if not path.is_file()]
    if missing:
        raise ValueError("IDE build is unavailable; missing: " + ", ".join(missing))
    verify_wrapper(root)
    return ([str(wrapper)] if os.name == "nt" else ["sh", str(wrapper)]) + [
        "--no-daemon", "--console=plain", *tasks]


def execute(task: str, root: Path, reference: str = "", output: str = "",
            python_executable: str = "", sqlite_driver: str = "", postgres_driver: str = "",
            openssh: str = "", mysql_driver: str = "", duckdb_driver: str = "",
            clickhouse_driver: str = "") -> int:
    if task == "help":
        print(HELP)
        return 0
    if task == "lint":
        lint(root)
        return 0
    if task == "audit":
        audit(root)
        return 0
    if task == "test":
        command = [sys.executable, "-m", "unittest", "discover", "-s", "tools/tests", "-v"]
    elif task in {"audit-reference", "audit-reference-check"}:
        if not reference.strip():
            raise ValueError("REFERENCE_DIR is required; supply an authorized reference IDE checkout")
        command = [sys.executable, "tools/audit_reference.py", "--source", reference,
                   "--output", output or "docs/audit/reference-inventory.json"]
        if task.endswith("-check"):
            command.append("--check")
    elif task == "test-gui":
        command = [sys.executable, "tools/ui_vm.py"]
    elif task in {"gui-bundle", "test-database"}:
        arguments = ["uiTestBundle"] if task == "gui-bundle" else [
            "test", "--tests", "org.openkaryon.karyoforge.database.*"]
        if sqlite_driver.strip():
            selected = (root / Path(sqlite_driver).expanduser()).resolve()
            if selected.suffix.lower() != ".jar" or not selected.is_file():
                raise ValueError("SQLITE_DRIVER must name an existing JDBC JAR")
            arguments.append(f"-PsqliteDriver={selected}")
        elif task == "test-database":
            raise ValueError("SQLITE_DRIVER is required; supply a verified SQLite JDBC JAR")
        command = gradle_command(root, arguments)
    elif task == "test-postgresql":
        if not postgres_driver.strip():
            raise ValueError("POSTGRES_DRIVER is required; supply a verified PostgreSQL JDBC JAR")
        command = [sys.executable, "tools/postgres_fixture.py", "--driver", postgres_driver]
        if openssh.strip():
            command.extend(["--openssh", openssh])
    elif task in {"test-mysql", "test-mariadb"}:
        engine = task.removeprefix("test-")
        if not mysql_driver.strip():
            raise ValueError(f"{engine.upper()}_DRIVER is required; supply the verified JDBC JAR")
        command = [sys.executable, "tools/mysql_fixture.py", "--engine", engine, "--driver", mysql_driver]
    elif task == "test-duckdb":
        if not duckdb_driver.strip():
            raise ValueError("DUCKDB_DRIVER is required; supply the verified DuckDB JDBC JAR")
        selected = (root / Path(duckdb_driver).expanduser()).resolve()
        if not selected.is_file() or selected.suffix.lower() != ".jar":
            raise ValueError("DUCKDB_DRIVER must name an existing local JAR")
        command = gradle_command(root, ["test", "--tests", "*DuckDbJdbcSessionTest", f"-PduckdbDriver={selected}"])
    elif task == "test-clickhouse":
        if not clickhouse_driver.strip():
            raise ValueError("CLICKHOUSE_DRIVER is required; supply the verified ClickHouse JDBC JAR")
        command = [sys.executable, "tools/clickhouse_fixture.py", "--driver", clickhouse_driver]
    elif task == "notebook-fixtures":
        command = [sys.executable, "tools/notebook_fixtures.py", "--prepare"]
    elif task in {"notebook-runtime", "test-notebook"}:
        if not python_executable.strip():
            raise ValueError("PYTHON_EXECUTABLE is required; choose an owned Python runtime")
        selected = Path(python_executable).expanduser()
        if not selected.is_absolute():
            selected = root / selected
        selected = selected.resolve()
        if not selected.is_file():
            raise ValueError("PYTHON_EXECUTABLE must name an existing interpreter file")
        if task == "notebook-runtime":
            command = [sys.executable, "tools/notebook_fixtures.py", "--prepare", "--python-executable", str(selected),
                       "--owned-runtime"]
        else:
            command = gradle_command(root, ["test", "--tests", "*Notebook*", "-PnotebookRuntimeTests=true",
                                            f"-PnotebookPythonExecutable={selected}"])
    elif task == "test-python":
        if not python_executable.strip():
            raise ValueError("PYTHON_EXECUTABLE is required; select an owned Python runtime with pytest installed")
        selected = Path(python_executable).expanduser()
        if not selected.is_absolute():
            selected = root / selected
        selected = selected.resolve()
        if not selected.is_file():
            raise ValueError("PYTHON_EXECUTABLE must name an existing interpreter file")
        command = gradle_command(root, ["test", "-PpythonRuntimeTests=true", f"-PpythonExecutable={selected}"])
    elif task in {"build", "verify", "test-ide", "branding", "test-branding", "run",
                  "dist-windows", "zip-windows", "verify-dist-windows", "package-windows",
                  "package-linux", "verify-dist-linux"}:
        tasks = {"build": ["buildPlugin", "verifyPluginStructure"],
                 "verify": ["verifyPlugin"], "test-ide": ["test"], "branding": ["brandingJar"],
                 "test-branding": ["verifyBranding"], "run": ["runIde"],
                 "dist-windows": ["stageWindows"], "zip-windows": ["zipWindows"],
                 "verify-dist-windows": ["verifyWindows"], "package-windows": ["packageWindows"],
                 "package-linux": ["packageLinux"], "verify-dist-linux": ["verifyLinuxPackage"]}[task]
        if task in {"branding", "test-branding", "run", "dist-windows", "zip-windows",
                    "verify-dist-windows", "package-windows", "package-linux", "verify-dist-linux"}:
            tasks.append(f"-PpythonCommand={sys.executable}")
        command = gradle_command(root, tasks)
    else:
        raise ValueError(f"Unknown task: {task}")
    return subprocess.run(command, cwd=root, check=False).returncode


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("task")
    parser.add_argument("--reference", default="")
    parser.add_argument("--output", default="")
    parser.add_argument("--python-executable", default="")
    parser.add_argument("--sqlite-driver", default="")
    parser.add_argument("--postgres-driver", default="")
    parser.add_argument("--openssh", default="")
    parser.add_argument("--mysql-driver", default="")
    parser.add_argument("--duckdb-driver", default="")
    parser.add_argument("--clickhouse-driver", default="")
    args = parser.parse_args()
    try:
        return execute(args.task, ROOT, args.reference, args.output, args.python_executable,
                       args.sqlite_driver, args.postgres_driver, args.openssh, args.mysql_driver, args.duckdb_driver, args.clickhouse_driver)
    except (OSError, ValueError, SyntaxError, KeyError, ET.ParseError) as error:
        print(f"Task failed: {error}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
