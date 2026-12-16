#!/usr/bin/env python3
"""Exercise the unpacked standalone product with a disposable test-only plugin."""

from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZipFile, ZIP_DEFLATED

from distribution_support import MARKER, PUBLIC_ID, verify_runtime


ROOT = Path(__file__).resolve().parents[1]
SUITE = ROOT / "installer/acceptance"
TESTS = ROOT / "src/test/java/org/openkaryon/karyoforge"
WIN = os.name == "nt"
DESCRIPTOR = """<idea-plugin>
  <id>karyoforge.qa.languages</id>
  <name>KaryoForge acceptance only</name>
  <version>1</version>
  <vendor>Local QA</vendor>
  <idea-version since-build="252" until-build="252.*"/>
  <depends>com.intellij.modules.platform</depends>
  <depends>com.intellij.java</depends>
  <depends>JUnit</depends>
  <depends>PythonCore</depends>
  <depends>org.jetbrains.kotlin</depends>
  <depends>org.openkaryon.karyoforge</depends>
  <depends>org.intellij.plugins.markdown</depends>
  <depends>org.jetbrains.idea.maven</depends>
  <depends>com.intellij.gradle</depends>
  <depends>Git4Idea</depends>
  <extensions defaultExtensionNs="org.jetbrains.kotlin">
    <supportsKotlinPluginMode supportsK2="true"/>
  </extensions>
</idea-plugin>
"""


def execute(profile: Path, binary: Path, name: str, arguments: list, env: dict) -> str:
    def quote(arg):
        value = str(arg).replace("\\", "/")
        if any(c in value for c in ('"', "\r", "\n")):
            raise ValueError("Invalid launcher argument")
        return '"' + value + '"'

    args = profile / (name + ".args")
    args.write_text("\n".join(map(quote, arguments)), encoding="utf-8")
    log = profile / (name + ".log")
    with log.open("w", encoding="utf-8") as output:
        result = subprocess.run([binary, "@" + str(args)], cwd=profile, env=env, stdout=output,
                                stderr=subprocess.STDOUT, timeout=600)
    text = log.read_text(encoding="utf-8", errors="replace")
    if result.returncode or any(line.startswith("ERROR:") for line in text.splitlines()):
        raise RuntimeError(f"{name} failed, see {log}")
    return text


def run(app: Path, libraries: Path, work: Path) -> None:
    marker = json.loads((app / MARKER).read_text(encoding="utf-8"))
    platform = "windows" if WIN else "linux"
    lock = json.loads((ROOT / f"installer/{platform}-artifacts.json").read_text(encoding="utf-8"))
    if marker["pluginId"] != PUBLIC_ID:
        raise ValueError("Expected standalone KaryoForge")
    verify_runtime(app, marker, lock["artifacts"]["jbr"] if WIN else lock["jbr"])
    product = json.loads((app / "product-info.json").read_text(encoding="utf-8"))
    launch = next(item for item in product["launch"] if item["os"].lower() == platform and item["arch"] == "amd64")
    runtime = app / "jbr"
    work.mkdir(parents=True, exist_ok=True)
    profile = Path(tempfile.mkdtemp(prefix="acceptance-", dir=work))
    print("Isolated profile and logs:", profile, flush=True)
    (profile / "tmp").mkdir()
    env = {name: value for name, value in os.environ.items() if name.upper() in {
        "SYSTEMROOT", "WINDIR", "TEMP", "TMP", "PATH", "PATHEXT", "USERPROFILE", "APPDATA", "LOCALAPPDATA",
        "HOMEDRIVE", "HOMEPATH", "USERNAME", "USERDOMAIN", "COMPUTERNAME", "NUMBER_OF_PROCESSORS",
        "PROCESSOR_ARCHITECTURE", "OS", "LANG", "LC_ALL", "HOME", "DISPLAY", "XAUTHORITY"}}
    framework = sorted(libraries.glob("*.jar"))
    if not any(jar.name == "test-framework-" + product["buildNumber"] + ".jar" for jar in framework):
        raise ValueError("Run prepareAcceptanceLibraries for the pinned platform")
    core = [app / "lib" / name for name in launch["bootClassPathJarNames"]]
    modules = sorted((app / "lib/modules").glob("*.jar"))
    classpath = os.pathsep.join(map(str, [*core, *modules, *framework]))
    # No plugin classes on the bootstrap classpath. The launcher checks actual owners.
    source = SUITE / "PackagedLanguageMain.java"
    bootstrap, classes = profile / "bootstrap", profile / "classes"
    javac = runtime / ("bin/javac.exe" if WIN else "bin/javac")
    compiler = ["-encoding", "UTF-8", "-proc:none", "-cp"]
    execute(profile, javac, "bootstrap", [*compiler, classpath, "-d", bootstrap, source], env)
    sources = [p for p in sorted(SUITE.glob("*.java")) if p != source]
    sources.extend([TESTS / "settings/ImportedPythonRunConfigurationTest.java",
                    TESTS / "settings/PythonHighlightingDefaultsIntegrationTest.java",
                    TESTS / "languages/markdown/MarkdownSourceFallbackIntegrationTest.java"])
    plugins = app / "plugins"
    compilation = os.pathsep.join([classpath, *map(str, sorted(plugins.rglob("*.jar")))])
    execute(profile, javac, "compile", [*compiler, compilation, "-d", classes, *sources], env)
    test_plugin = profile / "test-plugin"
    (test_plugin / "lib").mkdir(parents=True)
    with ZipFile(test_plugin / "lib/acceptance.jar", "w", ZIP_DEFLATED) as jar:
        jar.writestr("META-INF/plugin.xml", DESCRIPTOR)
        for file in sorted(classes.rglob("*.class")):
            jar.write(file, file.relative_to(classes).as_posix())
    paths = [path for path in sorted(plugins.iterdir()) if path.is_dir()] + [test_plugin]
    args = [arg.replace("%IDE_HOME%", str(app)).replace("$IDE_HOME", str(app)) for arg in launch["additionalJvmArguments"]
            if not arg.startswith("-Didea.paths.selector=")]
    options = (app / launch["vmOptionsFilePath"]).read_text(encoding="utf-8").splitlines()
    args.extend(arg for arg in options if arg and not arg.startswith(("#", "-Djdk.http.auth.tunneling.disabledSchemes=")))
    args.extend(["-Djava.awt.headless=true", "-Didea.is.unit.test=true", "-Didea.classpath.index.enabled=false",
                 "-Dintellij.testFramework.rethrow.logged.errors=true", "-Didea.force.use.core.classloader=false",
                 "-Didea.use.core.classloader.for.plugin.path=false", "-Dfile.encoding=UTF-8",
                 f"-Didea.home.path={app}", f"-Dkaryoforge.test.jdk.home={runtime}",
                 f"-Djava.io.tmpdir={profile / 'tmp'}", "-Dplugin.path=" + ",".join(map(str, paths))])
    args.extend(f"-Didea.{key}.path={profile / key}" for key in ("config", "system", "log", "plugins"))
    tests = ["qa.NotebookRecommendationTest", "qa.EditorWorkflowTest", "qa.ProjectDirectoryIconTest", "qa.JvmPackagedExecutionTest", "qa.JavaTestPlayIntegrationTest",
             "settings.ImportedPythonRunConfigurationTest", "settings.PythonHighlightingDefaultsIntegrationTest",
             "languages.markdown.MarkdownSourceFallbackIntegrationTest"]
    args.extend(["-cp", str(bootstrap) + os.pathsep + classpath, PUBLIC_ID + ".qa.PackagedLanguageMain"])
    args.extend(PUBLIC_ID + "." + test for test in tests)
    text = execute(profile, runtime / ("bin/java.exe" if WIN else "bin/java"), "native", args, env)
    if "KARYOFORGE_ACCEPTANCE tests=34 failures=0 ignored=0 " not in text:
        raise ValueError(f"Incomplete packaged test run, see {profile}")
    print(text.strip().splitlines()[-1])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--app", type=Path, required=True)
    parser.add_argument("--libraries", type=Path, default=ROOT / "build/acceptance-libs")
    parser.add_argument("--work", type=Path, default=ROOT / "build/packaged-tests")
    options = parser.parse_args()
    run(options.app.resolve(), options.libraries.resolve(), options.work.resolve())
