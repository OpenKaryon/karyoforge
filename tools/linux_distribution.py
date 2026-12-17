#!/usr/bin/env python3
"""Build an amd64 Debian package and verify its native KaryoForge launcher."""

from __future__ import annotations

import argparse
from copy import copy
import json
import os
from pathlib import Path
import platform
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile

from distribution_support import (
    build_identity, verify_identity, configure_vm, install_jbr, jar_inventory, verify_runtime,
    MARKER, PUBLIC_ID, archive_path, artifact, checksum, extract_zip, install_client_runtime, install_git_runtime, install_python_runtime, run, sha256, write_json,
)


ROOT = Path(__file__).resolve().parents[1]
WORK = ROOT / "build/linux"
INSTALLER = ROOT / "installer/linux"
OUTPUT = ROOT / "build/distributions"
VM_OPTIONS = "etc/karyoforge/karyoforge64.vmoptions"
# PythonCore loads native CatBoost on project open, even before an import is
# requested. Its amd64 binary uses SSSE3, which older virtual CPUs can lack.
# Keep the ordinary Python import chooser and leave local JVM conffiles intact.
IMPORT_RANKING = "-Dquickfix.ranking.ml=[IN_EXPERIMENT|ENABLED|DISABLED*]"


def launcher_arguments(arguments: list[str], selector: str) -> list[str]:
    retained = [arg for arg in arguments if not arg.startswith(
        ("-Didea.vendor.name=", "-Didea.paths.selector=", "-Dquickfix.ranking.ml="))]
    return retained + ["-Didea.vendor.name=OpenKaryon", f"-Didea.paths.selector={selector}", IMPORT_RANKING]


def read_json(path: Path) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def pins(inputs: dict) -> tuple[dict, dict, list[str]]:
    linux = read_json(ROOT / "installer/linux-artifacts.json")
    shared = read_json(ROOT / "installer/windows-artifacts.json")
    if any(document.get("schemaVersion") != 1 for document in (inputs, linux, shared)):
        raise ValueError("Unsupported distribution lock or build input schema")
    for name in ("platformVersion", "platformBuild"):
        if inputs[name] != linux[name] or inputs[name] != shared[name]:
            raise ValueError(f"Linux artifact pins disagree with Gradle: {name}")
    if inputs["pythonPluginVersion"] != shared["pythonPluginVersion"] or linux["architecture"] != "amd64":
        raise ValueError("Unexpected PythonCore version or Linux architecture")
    if not re.fullmatch(r"\d+\.\d+\.\d+(?:-SNAPSHOT)?", inputs["pluginVersion"]):
        raise ValueError("Unsupported distribution version")
    return linux, shared["artifacts"]["python"], shared["bundledPlugins"]


def debian_version(version: str) -> str:
    return version.replace("-SNAPSHOT", "~snapshot")


def profile_series(version: str) -> str:
    # Preserve the original X.Y.0 selector across compatible patch updates.
    return version.rsplit(".", 1)[0] + ".0"


def package_name(version: str) -> str:
    return f"karyoforge_{debian_version(version)}_amd64.deb"


def extract_platform(archive: Path, destination: Path, build: str, plugins: set[str]) -> None:
    if not hasattr(tarfile, "data_filter"):
        raise ValueError("Linux packaging requires Python with tarfile.data_filter (Python 3.12 or a patched distribution build)")
    prefix = f"idea-IC-{build}"
    with tarfile.open(archive, "r|gz") as source:
        for entry in source:
            path = archive_path(entry.name)
            if path.parts[0] != prefix:
                raise ValueError(f"Unexpected Linux SDK root: {path.parts[0]}")
            relative = path.parts[1:]
            if not relative:
                if not entry.isdir():
                    raise ValueError("The SDK root must be a directory")
                continue
            if relative[0] == "jbr":
                continue
            if relative[0] == "plugins" and len(relative) > 1 and relative[1] not in plugins:
                continue
            member = copy(entry)
            member.name = "/".join(relative)
            if member.islnk():
                link = archive_path(member.linkname)
                if len(link.parts) < 2 or link.parts[0] != prefix:
                    raise ValueError(f"Unexpected SDK hard-link target: {link}")
                member.linkname = "/".join(link.parts[1:])
            source.extract(member, path=destination, filter="data")


def install_file(source: Path, target: Path, *, mode=0o644, replacements=None) -> None:
    target.parent.mkdir(parents=True, exist_ok=True)
    if replacements is None:
        shutil.copyfile(source, target)
    else:
        data = source.read_text(encoding="utf-8")
        for key, text in replacements.items():
            data = data.replace(key, text)
        target.write_text(data, encoding="utf-8", newline="\n")
    target.chmod(mode)


def stage(root: Path, inputs: dict, platform_archive: Path, python_archive: Path,
          plugin_archive: Path, branding_archive: Path, python_runtime: Path, client_runtime: Path, git_runtime: Path, jbr: Path) -> None:
    linux, python_pin, bundled_plugins = pins(inputs)
    for archive, pin in ((platform_archive, linux["platform"]), (python_archive, python_pin)):
        if sha256(archive) != pin["sha256"]:
            raise ValueError(f"Checksum mismatch: {pin['name']}")
    app = root / "opt/karyoforge"
    app.mkdir(parents=True)
    print("Extracting pinned Linux IDE and bundled plugins", flush=True)
    extract_platform(platform_archive, app, linux["platformBuild"], set(bundled_plugins))
    install_jbr(jbr, app, linux["jbr"])
    extract_zip(python_archive, app / "plugins",
                lambda path: path.parts[:3] != ("python-ce", "helpers", "testResources"), executable_modes=True)
    install_client_runtime(app, client_runtime)
    install_git_runtime(app, git_runtime)
    install_python_runtime(app, python_runtime)
    extract_zip(plugin_archive, app / "plugins", lambda path: path.parts[0] == "karyoforge", executable_modes=True)
    plugins = set(bundled_plugins) | {"python-ce", "karyoforge"}
    for name in sorted(plugins):
        if not (app / "plugins" / name / "lib").is_dir():
            raise ValueError(f"Missing staged plugin: {name}")

    product = read_json(app / "product-info.json")
    if product["buildNumber"] != linux["platformBuild"] or product["productCode"] != "IC":
        raise ValueError("Unexpected Linux SDK identity")
    launch = next((item for item in product["launch"] if item["os"] == "Linux" and item["arch"] == "amd64"), None)
    if launch is None or launch["launcherPath"] != "bin/idea" or not os.access(app / "bin/idea", os.X_OK):
        raise ValueError("Unexpected Linux launcher")
    profile_version = profile_series(inputs["pluginVersion"])
    selector = "KaryoForge" + profile_version
    launch["startupWmClass"] = "jetbrains-karyoforge-"
    launch["bootClassPathJarNames"].insert(0, "karyoforge-branding.jar")
    launch["additionalJvmArguments"] = launcher_arguments(launch["additionalJvmArguments"], selector)
    product.update(name="KaryoForge", productVendor="OpenKaryon", envVarBaseName="KARYOFORGE",
                   dataDirectoryName=selector, svgIconPath="bin/karyoforge.svg")
    write_json(app / "product-info.json", product)
    install_file(branding_archive, app / "lib/karyoforge-branding.jar")
    icon = ROOT / "installer/branding/karyoforge.svg"
    install_file(icon, app / "bin/karyoforge.svg")
    install_file(icon, root / "usr/share/icons/hicolor/scalable/apps/karyoforge.svg")

    machine_options = root / VM_OPTIONS
    options = app.joinpath(*archive_path(launch["vmOptionsFilePath"]).parts)
    install_file(options, machine_options)
    configure_vm(machine_options)
    options.unlink()
    options.symlink_to(os.path.relpath(machine_options, options.parent))
    with (app / "bin/idea.properties").open("a", encoding="utf-8") as file:
        file.write(f"\nidea.config.path=${{user.home}}/.config/KaryoForge/{profile_version}\n"
                   f"idea.system.path=${{user.home}}/.cache/KaryoForge/{profile_version}\n"
                   "idea.plugins.path=${idea.config.path}/plugins\nidea.log.path=${idea.system.path}/log\n"
                   "ide.no.platform.update=true\nidea.disable.collect.statistics=true\n"
                   "idea.suppress.statistics.report=true\nidea.headless.enable.statistics=false\n")
    for folder in ("defaults", "managed"):
        (machine_options.parent / folder).mkdir()
    install_file(INSTALLER / "karyoforge", root / "usr/bin/karyoforge", mode=0o755,
                 replacements={"@VERSION@": profile_version})
    install_file(INSTALLER / "karyoforge.desktop", root / "usr/share/applications/karyoforge.desktop")
    notices = app / "openkaryon-license"
    for name in ("LICENSE", "NOTICE"):
        install_file(ROOT / name, notices / name)
    install_file(ROOT / "docs/LINUX_DISTRIBUTION.md", root / "usr/share/doc/karyoforge/distribution.md")
    manifest = {"schemaVersion": 1, "pluginId": PUBLIC_ID, "version": inputs["pluginVersion"],
                "platformBuild": "IC-" + linux["platformBuild"], "bundledPlugins": sorted(plugins),
                "sourceArtifacts": {"platform": linux["platform"], "python": python_pin, "jbr": linux["jbr"]},
                "jarSha256": jar_inventory(app, inputs["pluginVersion"]),
                **build_identity(inputs, plugin_archive, branding_archive, python_runtime)}
    verify_runtime(app, manifest, linux["jbr"])
    write_json(app / MARKER, manifest)
    write_json(notices / "COMPONENTS.json", manifest)

    debian = root / "DEBIAN"
    size = subprocess.check_output(["du", "-sk", str(root)], text=True).split()[0]
    install_file(INSTALLER / "control", debian / "control",
                 replacements={"@VERSION@": debian_version(inputs["pluginVersion"]), "@INSTALLED_SIZE@": size})
    (debian / "conffiles").write_text("/" + VM_OPTIONS + "\n", encoding="ascii")


def build(inputs: dict, archives: dict[str, Path], output: Path) -> None:
    with tempfile.TemporaryDirectory(prefix="karyoforge-debian-") as scratch:
        root = Path(scratch) / "root"
        stage(root, inputs, archives["platform.tar.gz"], archives["python.zip"], archives["plugin.zip"],
              archives["branding.jar"], archives["python-ce.jar"], archives["app-client.jar"],
              archives["vcs-git.jar"], archives["jbr.tar.gz"])
        with tempfile.TemporaryDirectory(prefix=".karyoforge-package-", dir=output) as target:
            name = package_name(inputs["pluginVersion"])
            package = Path(target) / name
            run(["dpkg-deb", "--root-owner-group", "--threads-max=2", "-Zxz", "-z3", "--build", root, package])
            checksum(package)
            package.replace(output / name)
            package.with_name(name + ".sha256").replace(output / (name + ".sha256"))
    print(f"Debian package ready: {output / name}", flush=True)


def check_package(archive: Path, inputs: dict) -> None:
    linux, _, plugins = pins(inputs)
    expected = archive.with_name(archive.name + ".sha256").read_text(encoding="ascii").split()
    if expected != [sha256(archive), archive.name]:
        raise ValueError("Debian archive checksum mismatch")
    for key, value in (("Package", "karyoforge"), ("Version", debian_version(inputs["pluginVersion"])),
                       ("Architecture", "amd64")):
        actual = subprocess.check_output(["dpkg-deb", "--field", str(archive), key], text=True).strip()
        if actual != value:
            raise ValueError(f"Unexpected Debian package {key}: {actual}")

    with tempfile.TemporaryDirectory(prefix="karyoforge-debian-verify-") as scratch:
        folder = Path(scratch)
        root = folder / "unpacked"
        run(["dpkg-deb", "--extract", archive, root])
        run(["dpkg-deb", "--control", archive, folder / "control"])
        if (folder / "control/conffiles").read_text(encoding="ascii").splitlines() != ["/" + VM_OPTIONS]:
            raise ValueError("The system JVM options must be a Debian conffile")
        app = root / "opt/karyoforge"
        manifest = read_json(app / MARKER)
        verify_runtime(app, manifest, linux["jbr"])
        verify_identity(manifest, inputs)
        if (manifest["pluginId"] != PUBLIC_ID or manifest["version"] != inputs["pluginVersion"]
                or manifest["platformBuild"] != "IC-" + linux["platformBuild"]
                or set(manifest["bundledPlugins"]) != set(plugins) | {"python-ce", "karyoforge"}):
            raise ValueError("Wrong distribution identity or plugin manifest")
        for file in ("usr/share/applications/karyoforge.desktop",
                     "usr/share/icons/hicolor/scalable/apps/karyoforge.svg", VM_OPTIONS):
            if not (root / file).is_file():
                raise ValueError(f"Missing package file: {file}")
        product = read_json(app / "product-info.json")
        launch = next((item for item in product["launch"] if item["os"] == "Linux" and item["arch"] == "amd64"), None)
        desktop = (root / "usr/share/applications/karyoforge.desktop").read_text(encoding="utf-8").splitlines()
        if (product["name"] != "KaryoForge" or product["productVendor"] != "OpenKaryon" or launch is None
                or launch["bootClassPathJarNames"][0] != "karyoforge-branding.jar"
                or [arg for arg in launch["additionalJvmArguments"]
                    if arg.startswith("-Dquickfix.ranking.ml=")] != [IMPORT_RANKING]
                or f'StartupWMClass={launch["startupWmClass"]}' not in desktop):
            raise ValueError("Linux desktop entry and branded launcher disagree")
        smoke(root, folder)


def smoke(root: Path, folder: Path) -> None:
    for role in ("everyday", "development"):
        profile = folder / role
        profile.mkdir()
        smoke_profile(root, profile, role)


def smoke_profile(root: Path, folder: Path, role: str) -> None:
    usage = folder / "config/options/karyoforge-usage.xml"
    usage.parent.mkdir(parents=True, exist_ok=True)
    usage.write_text('<application><component name="' + PUBLIC_ID + '.usage" version="1" onboarding="COMPLETED">'
                     '<roles><id value="' + role + '"/></roles></component></application>', encoding="utf-8")
    home = folder / "home"
    home.mkdir()
    options = folder / "verify.vmoptions"
    defaults = (root / VM_OPTIONS).read_text(encoding="utf-8")
    options.write_text(defaults + "\n"
                       "-Djava.awt.headless=true\n-Dide.browser.jcef.headless.enabled=false\n"
                       f"-Duser.home={home}\n-Didea.config.path={folder / 'config'}\n"
                       f"-Didea.system.path={folder / 'system'}\n-Didea.log.path={folder / 'log'}\n"
                       f"-Didea.plugins.path={folder / 'plugins'}\n", encoding="utf-8")
    env = {**os.environ, "HOME": str(home), "KARYOFORGE_VM_OPTIONS": str(options)}
    for name in ("IDEA_JDK", "KARYOFORGE_JDK", "JDK_HOME", "JAVA_HOME", "IDEA_PROPERTIES", "KARYOFORGE_PROPERTIES",
                 "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS"):
        env.pop(name, None)
    search = folder / "search"
    launch = [root / "usr/bin/karyoforge", "traverseUI", search, "true"]
    output = subprocess.run(list(map(str, launch)), env=env, cwd=home, text=True, errors="replace",
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=240)
    if output.returncode != 0:
        raise ValueError("Packaged Linux launcher failed:\n" + output.stdout[-5000:])
    for plugin, settings in {
        PUBLIC_ID: {PUBLIC_ID + ".settings", PUBLIC_ID + ".settings.runs", PUBLIC_ID + ".settings.projectSetup",
                    PUBLIC_ID + ".usage.defaults", PUBLIC_ID + ".usage.project"}
                   | ({PUBLIC_ID + ".settings.buildImports"} if role == "development" else set()),
        "PythonCore": {"com.jetbrains.python.configuration.PyIntegratedToolsModulesConfigurable"},
        "com.intellij.java": {"reference.projectsettings.compiler.javacompiler"},
        "org.jetbrains.kotlin": {"project.kotlinCompiler"},
        "JUnit": {"fileTemplates"},
        "Git4Idea": {"vcs.Git"},
        "com.intellij.gradle": {"reference.settingsdialog.project.gradle"},
        "org.jetbrains.idea.maven": {"MavenSettings", "reference.settings.project.maven.importing"},
    }.items():
        index = search / f"p-{plugin}-searchableOptions.json"
        if not index.is_file():
            raise ValueError(f"Missing settings index for {plugin}:\n{output.stdout[-5000:]}")
        actual = {json.loads(line)["id"] for line in index.read_text(encoding="utf-8").splitlines() if line.strip()}
        if not settings.issubset(actual):
            raise ValueError(f"Missing settings in standalone Linux startup: {plugin} {sorted(settings - actual)}")
    own_index = search / f"p-{PUBLIC_ID}-searchableOptions.json"
    own_ids = {json.loads(line)["id"] for line in own_index.read_text(encoding="utf-8").splitlines() if line.strip()}
    forbidden = {PUBLIC_ID + ".remote.hosts", PUBLIC_ID + ".settings.nextflow", PUBLIC_ID + ".settings.languageServers"}
    if role == "everyday":
        forbidden.add(PUBLIC_ID + ".settings.buildImports")
    if unexpected := own_ids & forbidden:
        raise ValueError(f"Unselected workflow settings in {role}: {sorted(unexpected)}")
    print("Debian package verified with Java, Kotlin, JUnit, Git, PythonCore, Gradle, Maven and KaryoForge", flush=True)


def container(image: str, inputs_path: Path, output: Path, action: str,
              archives: dict[str, Path] | None = None) -> None:
    arguments = ["docker", "run", "--rm", "--platform", "linux/amd64", "--network", "none",
                 "-v", f"{ROOT.as_posix()}:/source:ro", "-v", f"{output.as_posix()}:/output",
                 "-v", f"{inputs_path.as_posix()}:/inputs/gradle.json:ro"]
    paths = []
    for name, archive in (archives or {}).items():
        arguments.extend(["-v", f"{archive.resolve().as_posix()}:/inputs/{name}:ro"])
        paths.append("/inputs/" + name)
    run([*arguments, image, "python3", "/source/tools/linux_distribution.py", action,
         "--inputs", "/inputs/gradle.json", "--output", "/output", *paths])


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("package", "verify", "container-build", "container-check"))
    parser.add_argument("--inputs", type=Path, required=True)
    parser.add_argument("--output", type=Path, default=OUTPUT)
    parser.add_argument("archives", type=Path, nargs="*")
    args = parser.parse_intermixed_args()
    args.output = args.output.resolve()
    inputs = read_json(args.inputs)
    linux, python, _ = pins(inputs)
    name = package_name(inputs["pluginVersion"])
    if args.action in {"container-build", "container-check"}:
        if sys.platform != "linux" or platform.machine() not in {"amd64", "x86_64"}:
            raise ValueError("The Debian staging environment must be Linux amd64")
        if args.action == "container-build":
            if len(args.archives) != 8:
                raise ValueError("Expected eight Debian staging archives")
            build(inputs, {path.name: path for path in args.archives}, args.output)
        else:
            check_package(args.output / name, inputs)
        return

    if args.action == "package":
        args.output.mkdir(parents=True, exist_ok=True)
        extra = os.getenv("KARYOFORGE_LINUX_PLATFORM_ARCHIVE")
        candidates = [extra] if extra else inputs.get("linuxPlatformArchives", ())
        archives = {
            "platform.tar.gz": artifact(linux["platform"], WORK / "downloads", candidates),
            "python.zip": artifact(python, WORK / "downloads", inputs.get("pythonArchives", ())),
            "plugin.zip": Path(inputs["pluginArchive"]),
            "branding.jar": Path(inputs["brandingArchive"]),
            "python-ce.jar": Path(inputs["pythonRuntimeJar"]),
            "app-client.jar": Path(inputs["clientRuntimeJar"]),
            "vcs-git.jar": Path(inputs["gitRuntimeJar"]),
            "jbr.tar.gz": artifact(linux["jbr"], WORK / "downloads"),
        }
        if sys.platform == "linux" and platform.machine() in {"amd64", "x86_64"} and shutil.which("dpkg-deb"):
            build(inputs, archives, args.output)
        else:
            container(os.getenv("KARYOFORGE_LINUX_BUILDER_IMAGE", linux["builderImage"]),
                      args.inputs.resolve(), args.output, "container-build", archives)
    elif sys.platform == "linux" and platform.machine() in {"amd64", "x86_64"} and shutil.which("dpkg-deb"):
        check_package(args.output / name, inputs)
    else:
        image = os.getenv("KARYOFORGE_LINUX_RUNTIME_IMAGE")
        if not image:
            image = "karyoforge-linux-verifier:bookworm"
            run(["docker", "build", "--platform", "linux/amd64", "-t", image,
                 "--build-arg", "BUILDER_IMAGE=" + linux["builderImage"],
                 "-f", INSTALLER / "verification.Dockerfile", INSTALLER])
        container(image, args.inputs.resolve(), args.output, "container-check")


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, KeyError, tarfile.TarError, subprocess.SubprocessError) as error:
        raise SystemExit(f"Linux distribution failed: {error}") from error
