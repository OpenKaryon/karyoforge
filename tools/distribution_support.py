#!/usr/bin/env python3
"""Shared archive, checksum and provenance helpers for standalone distributions."""

from __future__ import annotations

import hashlib
import json
import re
from pathlib import Path, PurePosixPath
import shutil
import stat
import subprocess
import tarfile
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


GIT_JAR = "plugins/vcs-git/lib/vcs-git.jar"
GIT_ORIGINAL = "6857a41b5c13f49bcf60e416c07be59852faee41dc9898327240c1f01646ad78"
GIT_PATCHED = "97d5ba017e99cb7b3f47b0be2e929fb556b09a177d7294afdb9b5f075d187dd7"


def install_git_runtime(app: Path, runtime: Path) -> None:
    target = app / GIT_JAR
    if target.is_symlink() or sha256(target) != GIT_ORIGINAL:
        raise ValueError("Unexpected staged Git archive")
    if runtime.is_symlink() or sha256(runtime) != GIT_PATCHED:
        raise ValueError("Unexpected generated Git archive")
    shutil.copyfile(runtime, target)


CLIENT_ORIGINAL = "f1791ff550fc4f42e495c1f5ab65779661d002b3c55dc4183209c207345c7bc5"
CLIENT_PATCHED = "136e3dcf64613fc3ea281c3bbe6095d9dceb33cc06ffa365ff7ea1cbcb58868f"


def install_client_runtime(app: Path, runtime: Path) -> None:
    target = app / "lib/app-client.jar"
    if target.is_symlink() or sha256(target) != CLIENT_ORIGINAL:
        raise ValueError("Unexpected staged platform archive")
    if runtime.is_symlink() or sha256(runtime) != CLIENT_PATCHED:
        raise ValueError("Unexpected generated platform archive")
    shutil.copyfile(runtime, target)


GENERATOR = "plugins/python-ce/helpers/generator3/core.py"
GENERATOR_ORIGINAL = "631ec6db25eec496827b8c8d36af9ce3e3eea5386da33801d45e1f1b023bc0a5"
GENERATOR_PATCHED = "50387f5dc33074bfef00dd2fe3aac2442f212f5cc1af990b737838fda5ff8606"


def _sdk_cache_path(source: bytes) -> bytes:
    shared = b"os.path.join(os.path.dirname(self.output_dir), CACHE_DIR_NAME)"
    isolated = (b"os.path.join(os.path.dirname(self.output_dir), CACHE_DIR_NAME, "
                b"'sdk-' + os.path.basename(os.path.abspath(self.output_dir)))")
    if source.count(shared) != 1:
        raise ValueError("Unexpected Python skeleton generator input")
    return source.replace(shared, isolated)


def _generator_source(source: bytes) -> bytes:
    """Adapt only the pinned generator. Keep worker imports and remote state semantics intact."""
    source = _sdk_cache_path(source)
    support = (Path(__file__).resolve().parents[1] / "installer/python/skeleton_cache.py").read_bytes()
    edits = (
        (b"class SkeletonGenerator(object):", support + b"\n\nclass SkeletonGenerator(object):"),
        (b"    def discover_and_process_all_modules(self, name_pattern=None, builtins_only=False):",
         b"    def discover_and_process_all_modules(self, name_pattern=None, builtins_only=False):\n"
         b"        with _forge_sdk_lock(self.cache_dir):\n"
         b"            return self._discover_locked(name_pattern, builtins_only)\n\n"
         b"    def _discover_locked(self, name_pattern, builtins_only):"),
        (b"            self.process_module(mod.qname, mod.path)", b"            self._process_locked(mod.qname, mod.path)"),
        (b"    def process_module(self, mod_name, mod_path=None):",
         b"    def process_module(self, mod_name, mod_path=None):\n"
         b"        with _forge_sdk_lock(self.cache_dir):\n"
         b"            return self._process_locked(mod_name, mod_path)\n\n"
         b"    def _process_locked(self, mod_name, mod_path):"),
        # A separate subdirectory prevents copying every other built-in (including
        # damaged siblings) back into the SDK on every individual repair.
        (b"        hash_ = builtin_module_hash()",
         b"        hash_ = sha256_digest((builtin_module_hash() + mod_qname).encode('utf-8'))"),
        (b"            with fopen(path, 'r') as f:\n                return read_generator_version_from_header(f)",
         b"            if mod_qname in sys.builtin_module_names and not _forge_valid_builtin(path):\n"
         b"                return None\n"
         b"            try:\n"
         b"                with fopen(path, 'r') as f:\n"
         b"                    return read_generator_version_from_header(f)\n"
         b"            except UnicodeError:\n"
         b"                return None"),
        (b"        r.flush()\n",
         b"        r.flush()\n"
         b"        if module_name in sys.builtin_module_names:\n"
         b"            for path in skeleton_path_candidates(cache_dir, module_name, init_for_pkg=True):\n"
         b"                if os.path.isfile(path):\n"
         b"                    _forge_stamp_builtin(path)\n"
         b"                    break\n"),
    )
    for old, new in edits:
        if source.count(old) != 1:
            raise ValueError("Unexpected Python skeleton generator input")
        source = source.replace(old, new)
    return source


def isolate_skeleton_cache(helper: Path) -> None:
    """Keep concurrent SDK updates and repairs inside the extracted application."""
    if helper.is_symlink() or not helper.is_file():
        raise ValueError("Missing or linked Python skeleton generator")
    source = helper.read_bytes()
    if hashlib.sha256(source).hexdigest() != GENERATOR_ORIGINAL:
        raise ValueError("Unexpected Python skeleton generator input")
    patched = _generator_source(source)
    if hashlib.sha256(patched).hexdigest() != GENERATOR_PATCHED:
        raise ValueError("Unexpected Python skeleton generator output")
    helper.write_bytes(patched)


def install_python_runtime(app: Path, runtime: Path) -> None:
    """Adapt PythonCore only in the extracted standalone stage."""
    target = app / "plugins/python-ce/lib/python-ce.jar"
    if target.is_symlink() or sha256(target) != "134a18a12a3860a1395dcf327667220743e6c9e8f3fa50c6604884797c93070c":
        raise ValueError("Unexpected staged PythonCore archive")
    if sha256(runtime) != "f6fd73f55ad20f635d1d395660d00bb10495b702ed48a3d7731f76da5fec83c1":
        raise ValueError("Unexpected generated PythonCore archive")
    isolate_skeleton_cache(app / GENERATOR)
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


REQUIRED_PLUGINS = frozenset({
    "java", "Kotlin", "Groovy", "junit", "testng", "maven", "gradle", "gradle-java",
    "vcs-git", "python-ce", "karyoforge", "markdown", "platform-images",
})


def install_jbr(archive: Path, app: Path, pin: dict) -> None:
    if sha256(archive) != pin["sha256"]:
        raise ValueError("Unexpected JetBrains Runtime checksum")
    destination = app / "jbr"
    destination.mkdir()
    with tarfile.open(archive, "r|gz") as source:
        for entry in source:
            path = archive_path(entry.name)
            if path.parts[0] != pin["name"].removesuffix(".tar.gz") or entry.islnk():
                raise ValueError("Unexpected runtime archive layout")
            if len(path.parts) == 1 and entry.isdir():
                continue
            if len(path.parts) < 2:
                raise ValueError("Unexpected runtime root")
            entry.name = "/".join(path.parts[1:])
            source.extract(entry, path=destination, filter="data")
    validate_jbr(destination, pin)


def validate_jbr(home: Path, pin: dict) -> None:
    release = (home / "release").read_text(encoding="utf-8").splitlines()
    expected = {f'JAVA_RUNTIME_VERSION="{pin["runtimeVersion"]}"', 'OS_ARCH="x86_64"', f'OS_NAME="{pin["os"]}"'}
    if not expected.issubset(release):
        raise ValueError("Unexpected runtime version, OS or architecture")
    executable = "bin/java.exe" if pin["os"] == "Windows" else "bin/java"
    for name in (executable, "lib/modules", "legal/java.base/LICENSE"):
        if not (home / name).is_file():
            raise ValueError(f"Missing runtime file: {name}")
    if any("jcef" in path.name.lower() or "libcef" in path.name.lower() for path in home.rglob("*")):
        raise ValueError("Unexpected Chromium runtime")


def configure_vm(options: Path) -> None:
    # Preserve the SDK's launcher, diagnostics, module access and crash handling.
    values = ("-Xms64m", "-Xmx768m", "-XX:MinHeapFreeRatio=10", "-XX:MaxHeapFreeRatio=25",
              "-XX:JbrShrinkingGcMaxHeapFreeRatio=20", "-XX:G1PeriodicGCInterval=15000",
              "-XX:G1PeriodicGCSystemLoadThreshold=0", "-XX:SoftRefLRUPolicyMSPerMB=50",
              "-Dfile-page-cache.cache-capacity-mb=128", "-Didea.paged.storage.page.size=1",
              "-Didea.index.use.pooled.page.allocator=false", "-Ddisable.python.cache.update=true",
              "-Dintellij.platform.load.app.info.from.resources=true")
    keys = ("-Xms", "-Xmx") + tuple(value.partition("=")[0] + "=" for value in values[2:])
    original = options.read_text(encoding="utf-8").splitlines()
    retained = [line for line in original if not line.strip().startswith(keys)]
    options.write_text("\n".join([*retained, *values]) + "\n", encoding="utf-8", newline="\n")


def jar_inventory(app: Path, version: str) -> dict[str, str]:
    # Compiler and Maven distribution JARs also live outside plugin lib directories.
    jars = {file.relative_to(app).as_posix(): file for file in sorted(app.rglob("*.jar")) if file.is_file()}
    required = {"lib/karyoforge-branding.jar", "plugins/java/lib/java-impl.jar", "plugins/java/lib/jps-builders.jar",
                "plugins/Kotlin/lib/kotlin-plugin.jar", "plugins/Kotlin/kotlinc/lib/kotlin-compiler.jar",
                "plugins/Kotlin/kotlinc/lib/kotlin-stdlib.jar", "plugins/Groovy/lib/Groovy.jar",
                "plugins/junit/lib/junit.jar", "plugins/junit/lib/junit5-rt.jar", "plugins/testng/lib/testng-plugin.jar",
                "plugins/gradle/lib/gradle.jar", "plugins/gradle-java/lib/gradle-java.jar", "plugins/maven/lib/maven.jar",
                "plugins/vcs-git/lib/vcs-git.jar", "plugins/python-ce/lib/python-ce.jar"}
    plugin = f"plugins/karyoforge/lib/karyoforge-{version}.jar"
    if missing := (required | {plugin}) - jars.keys():
        raise ValueError(f"Missing distribution libraries: {sorted(missing)}")
    expected = {
        GIT_JAR: {"git4idea/ui/branch/dashboard/FilteringBranchesTree.class"},
        "lib/app-client.jar": {"com/intellij/openapi/updateSettings/impl/pluginsAdvertisement/"
                               "PluginAdvertiserEditorNotificationProvider.class"},
        plugin: {"org/openkaryon/karyoforge/" + name + ".class" for name in (
            "notebook/editor/NotebookEditor", "database/ui/DatabasesToolWindowFactory",
            "languages/python/PythonHighlightingDefaults")},
        "plugins/python-ce/lib/python-ce.jar": {"com/jetbrains/python/" + name + ".class" for name in (
            "sdk/PythonSdkUtil", "psi/impl/PyBuiltinCache$Companion", "codeInsight/typing/PyTypingTypeProvider",
            "packaging/pip/PipRepositoryManager", "run/configuration/AbstractPythonConfigurationFragmentedEditor")},
    }
    owners = {name: owner for owner, names in expected.items() for name in names}
    found = set()
    hashes = {}
    for name, file in jars.items():
        if file.is_symlink() or not file.resolve().is_relative_to(app.resolve()):
            raise ValueError(f"Unexpected linked library: {name}")
        hashes[name] = sha256(file)
        with ZipFile(file) as jar:
            for entry in jar.namelist():
                if entry in owners:
                    if name != owners[entry] or entry in found:
                        raise ValueError(f"Ambiguous class owner: {entry} in {name}")
                    found.add(entry)
    if hashes.get(GIT_JAR) != GIT_PATCHED:
        raise ValueError("Unexpected installed Git archive")
    if hashes.get("lib/app-client.jar") != CLIENT_PATCHED:
        raise ValueError("Unexpected installed platform archive")
    if found != owners.keys():
        raise ValueError(f"Missing distribution classes: {sorted(owners.keys() - found)}")
    return hashes


def build_identity(inputs: dict, plugin: Path, branding: Path, python: Path) -> dict:
    identity = {"sourceSha256": inputs["sourceSha256"], "pluginSha256": sha256(plugin),
                "brandingSha256": sha256(branding), "pythonRuntimeSha256": sha256(python)}
    verify_identity(identity, inputs)
    return identity


def verify_identity(marker: dict, inputs: dict) -> None:
    for key in ("sourceSha256", "pluginSha256", "brandingSha256", "pythonRuntimeSha256"):
        if not re.fullmatch(r"[a-f0-9]{64}", marker.get(key, "")) or marker[key] != inputs.get(key):
            raise ValueError(f"Distribution input mismatch: {key}")


def verify_stamp(app: Path, marker: dict) -> None:
    verify_identity(marker, marker)
    for name, key in (("lib/karyoforge-branding.jar", "brandingSha256"),
                      ("plugins/python-ce/lib/python-ce.jar", "pythonRuntimeSha256")):
        if marker["jarSha256"].get(name) != marker[key]:
            raise ValueError(f"Staged archive mismatch: {name}")
    plugin = f"plugins/karyoforge/lib/karyoforge-{marker['version']}.jar"
    with ZipFile(app / plugin) as archive:
        stamp = "META-INF/karyoforge-source.sha256"
        if archive.namelist().count(stamp) != 1 or archive.read(stamp) != (marker["sourceSha256"] + "\n").encode("ascii"):
            raise ValueError("Missing or stale plugin source stamp")


def verify_runtime(app: Path, marker: dict, pin: dict) -> None:
    plugins = {file.name for file in (app / "plugins").iterdir() if file.is_dir()}
    if not REQUIRED_PLUGINS.issubset(plugins) or plugins != set(marker["bundledPlugins"]):
        raise ValueError("Unexpected runtime plugins")
    validate_jbr(app / "jbr", pin)
    if marker["sourceArtifacts"]["jbr"]["sha256"] != pin["sha256"]:
        raise ValueError("Runtime provenance mismatch")
    if marker["jarSha256"] != jar_inventory(app, marker["version"]):
        raise ValueError("Library inventory mismatch")
    generator = app / GENERATOR
    if generator.is_symlink() or not generator.is_file() or sha256(generator) != GENERATOR_PATCHED:
        raise ValueError("Installed Python skeleton generator mismatch")
    verify_stamp(app, marker)
