import groovy.json.JsonOutput
import java.security.MessageDigest
import org.jetbrains.intellij.platform.gradle.tasks.RunIdeTask
import org.jetbrains.intellij.platform.gradle.tasks.PrepareSandboxTask

import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.tasks.VerifyPluginTask

plugins {
    java
    kotlin("jvm") version "2.2.20"
    id("org.jetbrains.intellij.platform") version "2.19.0"
}

group = "org.openkaryon.karyoforge"
version = providers.gradleProperty("pluginVersion").get()

// GUI sources and their runtime are isolated from the Java product plugin.
sourceSets { create("uiTest") }

tasks.named<Copy>("processUiTestResources") {
    from("src/test/resources/genome") { into("genome") }
    from("src/test/resources/variant") { include("annotated.vcf"); into("variant") }
}
val htsjdkSources by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
    attributes.attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.EXTERNAL))
}
val uiTestImplementation by configurations.getting
val uiTestRuntimeOnly by configurations.getting

repositories {
    mavenCentral()
    ivy {
        name = "htsjdkReleaseSource"
        url = uri("https://codeload.github.com")
        patternLayout { artifact("samtools/htsjdk/zip/[revision]") }
        metadataSources { artifact() }
        content { includeModule("org.openkaryon.thirdparty", "htsjdk-source") }
    }
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    // Owned alignment decoders use JDK inflation and explicit pure Java codec dependencies.
    implementation("com.github.samtools:htsjdk:6.0.0") { isTransitive = false }
    implementation("org.apache.commons:commons-compress:1.28.0") { isTransitive = false }
    implementation("commons-io:commons-io:2.22.0") { isTransitive = false }
    implementation("org.apache.commons:commons-lang3:3.22.0") { isTransitive = false }
    implementation("org.tukaani:xz:1.12") { isTransitive = false }
    add(htsjdkSources.name, "org.openkaryon.thirdparty:htsjdk-source:0d106fb9b3eb0ad3ddd689619922d60cdc056f35@zip")
    compileOnly("org.jetbrains:annotations:26.0.2")
    testImplementation("junit:junit:4.13.2")
    uiTestImplementation("org.jetbrains.kotlin:kotlin-stdlib:2.2.20")
    uiTestImplementation("org.junit.jupiter:junit-jupiter:5.12.2")
    uiTestImplementation("org.kodein.di:kodein-di-jvm:7.20.2")
    uiTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.10.1")
    uiTestRuntimeOnly("org.junit.platform:junit-platform-console:1.12.2")
    intellijPlatform {
        intellijIdeaCommunity(providers.gradleProperty("platformVersion"))
        plugin("PythonCore", providers.gradleProperty("pythonPluginVersion").get())
        // The standalone IDE can load R Language from the user's plugin directory.
        plugin("R4Intellij", providers.gradleProperty("rEditorPluginVersion").get())
        plugin("com.redhat.devtools.lsp4ij", providers.gradleProperty("lsp4ijPluginVersion").get())
        bundledPlugin("org.jetbrains.plugins.textmate")
        bundledPlugin("org.jetbrains.plugins.yaml")
        bundledPlugin("org.intellij.plugins.markdown")
        bundledPlugin("org.intellij.intelliLang")
        testFramework(TestFrameworkType.Platform, providers.gradleProperty("platformBuild").get())
        testBundledModule("intellij.spellchecker")
        bundledPlugin("org.toml.lang")
        bundledPlugin("com.intellij.modules.json")
        bundledPlugin("org.jetbrains.plugins.terminal")
        bundledPlugin("org.jetbrains.idea.maven")
        testBundledPlugin("com.intellij.java")
        testBundledPlugin("org.jetbrains.completion.full.line")
        javaCompiler(providers.gradleProperty("platformBuild").get())
        testFramework(TestFrameworkType.Starter, providers.gradleProperty("platformBuild").get(), configurationName = "uiTestImplementation")
        pluginVerifier("1.410")
    }
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(21)
}

kotlin { jvmToolchain(21) }

val stageHtsjdkLegal by tasks.registering(Sync::class) {
    into(layout.buildDirectory.dir("legal/htsjdk"))
    from(layout.projectDirectory.dir("licenses/htsjdk"))
    val expectedHtsjdkSource = "1f2864604904271d6055544ce50164ccb0e2cd7865be5e1e315af24c1918322f"
    inputs.property("htsjdkFullSourceSHA256", expectedHtsjdkSource)
    doFirst {
        val digest = MessageDigest.getInstance("SHA-256")
        htsjdkSources.singleFile.inputStream().use { stream ->
            val buffer = ByteArray(65536)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        check(digest.digest().joinToString("") { "%02x".format(it) } == expectedHtsjdkSource) {
            "The pinned HTSJDK release source checksum differs"
        }
    }
    from(htsjdkSources) {
        rename { "htsjdk-6.0.0-full-source.zip" }
    }
 }

tasks.withType<PrepareSandboxTask>().configureEach {
    from(stageHtsjdkLegal) { into(pluginName.map { "$it/licenses/htsjdk" }) }
    from(layout.projectDirectory.dir("licenses/xz")) { into(pluginName.map { "$it/licenses/xz" }) }
}

// Bind the distributed plugin to its product sources, including installer inputs.
// This is a consistency check for local builds, not a signature or a Git identity.
val productSources = fileTree(projectDir) {
    include("src/main/**", "installer/**", "licenses/**", "gradle/**",
        "build.gradle.kts", "settings.gradle.kts", "gradle.properties", "LICENSE", "NOTICE",
        "tools/*distribution*.py", "tools/*branding*.py")
    exclude("**/__pycache__/**", "**/*.pyc", "**/*.pyo", "installer/acceptance/**")
}
fun digestOf(file: File): String =
    MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }

fun productDigest(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val sources = productSources.files.associateBy { it.relativeTo(projectDir).invariantSeparatorsPath }
    for ((name, file) in sources.toSortedMap()) {
        digest.update(name.toByteArray(Charsets.UTF_8))
        digest.update(0.toByte())
        digest.update(digestOf(file).toByteArray(Charsets.US_ASCII))
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

val sourceStamp = layout.buildDirectory.file("provenance/karyoforge-source.sha256")
val writeSourceStamp = tasks.register("writeSourceStamp") {
    inputs.files(productSources).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file(sourceStamp)
    doLast {
        sourceStamp.get().asFile.apply {
            parentFile.mkdirs()
            writeText(productDigest() + "\n")
        }
    }
}

tasks.processResources {
    from(writeSourceStamp) { into("META-INF") }
    exclude("**/__pycache__", "**/__pycache__/**", "**/*.pyc", "**/*.pyo")
    from(files("LICENSE", "NOTICE")) {
        into("META-INF")
    }
}

intellijPlatform {
    autoReload = false
    pluginConfiguration {
        version = project.version.toString()
        ideaVersion {
            sinceBuild = providers.gradleProperty("platformBuild")
            untilBuild = providers.gradleProperty("platformBuild")
        }
    }
    pluginVerification {
        ides {
            current()
        }
        failureLevel = listOf(
            VerifyPluginTask.FailureLevel.COMPATIBILITY_PROBLEMS,
            VerifyPluginTask.FailureLevel.INVALID_PLUGIN,
            VerifyPluginTask.FailureLevel.MISSING_DEPENDENCIES,
            VerifyPluginTask.FailureLevel.INTERNAL_API_USAGES,
            VerifyPluginTask.FailureLevel.OVERRIDE_ONLY_API_USAGES,
        )
    }
}

tasks.named<VerifyPluginTask>("verifyPlugin") {
    dependsOn("stageVerifierPlugins")
    systemProperty("plugin.verifier.home.dir", layout.buildDirectory.dir("pluginVerifierHome").get().asFile.absolutePath)
    offline.set(true)
}

tasks.register<Copy>("stageVerifierPlugins") {
    from(configurations.named("intellijPlatformPlugin"))
    into(layout.buildDirectory.dir("pluginVerifierHome/loaded-plugins"))
}

tasks.test {
    dependsOn("brandingJar")
    systemProperty("idea.vendor.name", "OpenKaryon")
    systemProperty("intellij.platform.load.app.info.from.resources", "true")
    systemProperty("idea.disable.collect.statistics", "true")
    systemProperty("idea.suppress.statistics.report", "true")
    systemProperty("idea.headless.enable.statistics", "false")
    if (providers.environmentVariable("KARYOFORGE_JUPYTER_TEST_URL").orNull.isNullOrBlank()) {
        exclude("**/NotebookRemoteServerTest.class")
    }
    if (providers.environmentVariable("KARYOFORGE_JUPYTER_TEST_URL").orNull.isNullOrBlank()
        || !providers.gradleProperty("notebookWidgetServerTests").orElse("false").get().toBoolean()) {
        exclude("**/NotebookRemoteWidgetTest.class")
    }
    val goplsExecutable = providers.gradleProperty("goplsExecutable").orElse("").get()
    if (goplsExecutable.isBlank()) exclude("**/GoLanguageServerIntegrationTest.class")
    systemProperty("karyoforge.gopls.executable", goplsExecutable)
    val rustAnalyzerExecutable = providers.gradleProperty("rustAnalyzerExecutable").orElse("").get()
    if (rustAnalyzerExecutable.isBlank()) exclude("**/RustLanguageServerIntegrationTest.class")
    systemProperty("karyoforge.rustAnalyzer.executable", rustAnalyzerExecutable)
    val clangdExecutable = providers.gradleProperty("clangdExecutable").orElse("").get()
    if (clangdExecutable.isBlank()) exclude("**/ClangdIntegrationTest.class")
    systemProperty("karyoforge.clangd.executable", clangdExecutable)
    systemProperty("karyoforge.clang.executable", providers.gradleProperty("clangExecutable").orElse("").get())
    val csharpLsExecutable = providers.gradleProperty("csharpLsExecutable").orElse("").get()
    if (csharpLsExecutable.isBlank()) exclude("**/CSharpLanguageServerIntegrationTest.class")
    systemProperty("karyoforge.csharpLs.executable", csharpLsExecutable)
    systemProperty("karyoforge.dotnet.executable", providers.gradleProperty("dotnetExecutable").orElse("dotnet").get())
    val makeLsExecutable = providers.gradleProperty("makeLsExecutable").orElse("").get()
    if (makeLsExecutable.isBlank()) exclude("**/MakefileLanguageServerIntegrationTest.class")
    systemProperty("karyoforge.makeLs.executable", makeLsExecutable)
    val phpactorPhar = providers.gradleProperty("phpactorPhar").orElse("").get()
    if (phpactorPhar.isBlank()) exclude("**/PhpactorIntegrationTest.class")
    systemProperty("karyoforge.phpactor.phar", phpactorPhar)
    systemProperty("karyoforge.phpactor.docker", providers.gradleProperty("phpactorDockerExecutable").orElse("").get())
    systemProperty("karyoforge.phpactor.image", providers.gradleProperty("phpactorDockerImage").orElse("").get())
    val hlsExecutable = providers.gradleProperty("hlsExecutable").orElse("").get()
    if (hlsExecutable.isBlank()) exclude("**/HaskellLanguageServerIntegrationTest.class")
    systemProperty("karyoforge.haskell.executable", hlsExecutable)
    systemProperty("karyoforge.haskell.ghcDirectory", providers.gradleProperty("haskellGhcDirectory").orElse("").get())
    val juliaExecutable = providers.gradleProperty("juliaExecutable").orElse("").get()
    if (juliaExecutable.isBlank()) exclude("**/JuliaLanguageServerIntegrationTest.class")
    systemProperty("karyoforge.julia.executable", juliaExecutable)
    systemProperty("karyoforge.julia.serverProject", providers.gradleProperty("juliaServerProject").orElse("").get())
    systemProperty("karyoforge.julia.depot", providers.gradleProperty("juliaDepot").orElse("").get())
    val bentenPythonExecutable = providers.gradleProperty("bentenPythonExecutable").orElse("").get()
    if (bentenPythonExecutable.isBlank()) exclude("**/BentenIntegrationTest.class")
    systemProperty("karyoforge.benten.python", bentenPythonExecutable)
    val sprocketExecutable = providers.gradleProperty("sprocketExecutable").orElse("").get()
    if (sprocketExecutable.isBlank()) exclude("**/SprocketIntegrationTest.class")
    systemProperty("karyoforge.sprocket.executable", sprocketExecutable)
    val fortlsExecutable = providers.gradleProperty("fortlsExecutable").orElse("").get()
    if (fortlsExecutable.isBlank()) exclude("**/FortlsIntegrationTest.class")
    systemProperty("karyoforge.fortls.executable", fortlsExecutable)
    val m68kServerEntryPoint = providers.gradleProperty("m68kServerEntryPoint").orElse("").get()
    if (m68kServerEntryPoint.isBlank()) exclude("**/M68kLanguageServerIntegrationTest.class")
    systemProperty("karyoforge.m68k.server", m68kServerEntryPoint)
    systemProperty("karyoforge.m68k.node", providers.gradleProperty("m68kNodeExecutable").orElse("").get())
    val nextflowServerJar = providers.gradleProperty("nextflowServerJar").orElse("").get()
    if (nextflowServerJar.isBlank()) exclude("**/NextflowServerIntegrationTest.class")
    systemProperty("karyoforge.nextflow.server.jar", nextflowServerJar)
    val nextflowRunCommand = providers.gradleProperty("nextflowRunCommand").orElse("").get()
    if (nextflowRunCommand.isBlank()) exclude("**/NextflowRuntimeIntegrationTest.class")
    systemProperty("karyoforge.nextflow.command", nextflowRunCommand)
    val snakemakeRunCommand = providers.gradleProperty("snakemakeRunCommand").orElse("").get()
    if (snakemakeRunCommand.isBlank()) exclude("**/SnakemakeRuntimeIntegrationTest.class")
    systemProperty("karyoforge.snakemake.command", snakemakeRunCommand)
    val rScriptCommand = providers.gradleProperty("rScriptCommand").orElse("").get()
    if (rScriptCommand.isBlank()) exclude("**/RScriptRuntimeIntegrationTest.class")
    systemProperty("karyoforge.rscript.command", rScriptCommand)
    val renvLibrary = providers.gradleProperty("renvLibrary").orElse("").get()
    if (rScriptCommand.isBlank() || renvLibrary.isBlank()) exclude("**/RenvRuntimeIntegrationTest.class")
    systemProperty("karyoforge.renv.library", renvLibrary)
    for (engine in listOf("Docker", "Podman")) {
        val command = providers.gradleProperty("container" + engine + "Command").orElse("").get()
        val image = providers.gradleProperty("container" + engine + "Image").orElse("").get()
        if (command.isBlank() || image.isBlank()) exclude("**/" + engine + "RunIntegrationTest.class")
        systemProperty("karyoforge.container." + engine.lowercase() + ".command", command)
        systemProperty("karyoforge.container." + engine.lowercase() + ".image", image)
    }
    val sshFixture = providers.gradleProperty("sshFixtureProfile").orElse("").get()
    if (sshFixture.isBlank()) {
        exclude("**/SshProtocolIntegrationTest.class")
        exclude("**/SshRuntimeIntegrationTest.class")
        exclude("**/RemoteToolsRuntimeIntegrationTest.class")
        exclude("**/SlurmRuntimeIntegrationTest.class")
        exclude("**/SlurmJobsPanelRuntimeIntegrationTest.class")
        exclude("**/SlurmRunIntegrationTest.class")
    }
    systemProperty("karyoforge.ssh.fixture", sshFixture)
    val sifHostDirectory = providers.gradleProperty("sifHostDirectory").orElse("").get()
    systemProperty("karyoforge.sif.host.directory", sifHostDirectory)
    for (runtime in listOf("Apptainer", "Singularity")) {
        val values = listOf("Command", "Image", "LinuxDirectory").map {
            providers.gradleProperty("sif" + runtime + it).orElse("").get()
        }
        if (sifHostDirectory.isBlank() || values.any { it.isBlank() }) exclude("**/" + runtime + "RunIntegrationTest.class")
        for ((index, field) in listOf("command", "image", "directory").withIndex()) {
            systemProperty("karyoforge.sif." + runtime.lowercase() + "." + field, values[index])
        }
    }
    val containerJupyterImage = providers.gradleProperty("containerJupyterImage").orElse("").get()
    if (containerJupyterImage.isBlank()) exclude("**/ContainerJupyterIntegrationTest.class")
    systemProperty("karyoforge.container.jupyter.image", containerJupyterImage)
    val runVenv = providers.gradleProperty("runVenvPrefix").orElse("").get()
    if (runVenv.isBlank()) exclude("**/VenvRuntimeIntegrationTest.class")
    systemProperty("karyoforge.run.venv", runVenv)
    val jupyterRunCommand = providers.gradleProperty("jupyterRunCommand").orElse("").get()
    if (jupyterRunCommand.isBlank()) exclude("**/JupyterRuntimeIntegrationTest.class")
    systemProperty("karyoforge.jupyter.command", jupyterRunCommand)
    val condaRunPrefix = providers.gradleProperty("condaRunPrefix").orElse("").get()
    if (condaRunPrefix.isBlank()) exclude("**/CondaRuntimeIntegrationTest.class")
    systemProperty("karyoforge.conda.prefix", condaRunPrefix)
    systemProperty("karyoforge.conda.manager", providers.gradleProperty("condaManagerCommand").orElse("").get())
    systemProperty("karyoforge.mamba.manager", providers.gradleProperty("mambaManagerCommand").orElse("").get())
    systemProperty("karyoforge.micromamba.manager", providers.gradleProperty("micromambaManagerCommand").orElse("").get())
    val consentProfile = layout.buildDirectory.dir("test-profile").get().asFile
    environment("APPDATA", consentProfile.resolve("roaming").absolutePath)
    environment("LOCALAPPDATA", consentProfile.resolve("local").absolutePath)
    doFirst {
        classpath = files(tasks.named<Jar>("brandingJar").flatMap { it.archiveFile }) + classpath
    }
    if (!providers.gradleProperty("pythonRuntimeTests").orElse("false").get().toBoolean()) {
        exclude("**/PythonRuntimeIntegrationTest.class")
        exclude("**/InstalledPackageListingTest.class")
    }
    if (!providers.gradleProperty("pythonNetworkTests").orElse("false").get().toBoolean()) {
        exclude("**/PythonNetworkPackageTest.class")
    }
    if (!providers.gradleProperty("notebookRuntimeTests").orElse("false").get().toBoolean()) {
        exclude("**/NotebookProbeProcessTest.class")
        exclude("**/LocalNotebookKernelTest.class")
        exclude("**/NotebookExecutionIntegrationTest.class")
        exclude("**/NotebookKernelspecIntegrationTest.class")
        exclude("**/NotebookInputIntegrationTest.class")
        exclude("**/NotebookWidgetIntegrationTest.class")
    }
    systemProperty("karyoforge.notebook.python", providers.gradleProperty("notebookPythonExecutable").orElse("").get())
    systemProperty("karyoforge.python.executable", providers.gradleProperty("pythonExecutable").orElse("").get())
    if (providers.gradleProperty("pythonExecutable").orElse("").get().isBlank()) exclude("**/StudyPythonRuntimeIntegrationTest.class")
    if (providers.gradleProperty("pythonExecutable").orElse("").get().isBlank()) exclude("**/SetupPythonRuntimeIntegrationTest.class")
    // Keep tests headless and independent from the owner's normal IDE profile.
    systemProperty("java.awt.headless", "true")
    val nativeDirectory = layout.buildDirectory.dir("native-test").get().asFile
    systemProperty("winp.folder.preferred", nativeDirectory.absolutePath)
    doFirst {
        nativeDirectory.mkdirs()
    }
    val sqliteDriver = providers.gradleProperty("sqliteDriver").orElse("").get()
    if (sqliteDriver.isBlank()) {
        exclude("**/SqliteJdbcSessionTest.class")
        exclude("**/SharedSqliteDriverTest.class")
        exclude("**/DatabaseEditorResultsTest.class")
        exclude("**/DatabaseUsageOwnershipTest.class")
    }
    systemProperty("karyoforge.database.sqlite.driver", sqliteDriver)
    val postgresDriver = providers.gradleProperty("postgresDriver").orElse("").get()
    if (postgresDriver.isBlank()) exclude("**/PostgresqlJdbcSessionTest.class")
    systemProperty("karyoforge.database.postgresql.driver", postgresDriver)
    val mysqlDriver = providers.gradleProperty("mysqlDriver").orElse("").get()
    if (mysqlDriver.isBlank()) exclude("**/MysqlJdbcSessionTest.class")
    systemProperty("karyoforge.database.mysql.driver", mysqlDriver)
    val duckDriver = providers.gradleProperty("duckdbDriver").orElse("").get()
    if (duckDriver.isBlank()) exclude("**/DuckDbJdbcSessionTest.class")
    systemProperty("karyoforge.database.duckdb.driver", duckDriver)
    val clickhouseDriver = providers.gradleProperty("clickhouseDriver").orElse("").get()
    if (clickhouseDriver.isBlank()) exclude("**/ClickHouseJdbcSessionTest.class")
    systemProperty("karyoforge.database.clickhouse.driver", clickhouseDriver)
    if (!providers.gradleProperty("postgresSshTests").orElse("false").get().toBoolean()) {
        exclude("**/PostgresqlSshJdbcSessionTest.class")
    }
    maxHeapSize = if (providers.gradleProperty("pythonRuntimeTests").orElse("false").get().toBoolean()) "2g" else "1g"
}

tasks.withType<JavaExec>().configureEach {
    systemProperty("idea.disable.collect.statistics", "true")
    systemProperty("idea.suppress.statistics.report", "true")
    systemProperty("idea.headless.enable.statistics", "false")
    val nativeDirectory = layout.buildDirectory.dir("native").get().asFile
    systemProperty("winp.folder.preferred", nativeDirectory.absolutePath)
    doFirst {
        nativeDirectory.mkdirs()
    }
}

val brandingOutput = layout.buildDirectory.dir("branding/resources")
val developmentIde = tasks.named<RunIdeTask>("runIde")
val sdkDirectory = providers.provider { developmentIde.get().platformPath.toFile() }
// Build outside plugin archives and dependency caches. Tests and both standalone
// distributions consume this same checked copy of the bundled PythonCore runtime.
val pythonRuntimeJar = layout.buildDirectory.file("compatibility/python-ce.jar")
val gitRuntimeJar = layout.buildDirectory.file("compatibility/vcs-git.jar")
val clientRuntimeJar = layout.buildDirectory.file("compatibility/app-client.jar")
val compileStubRoots = tasks.register<JavaCompile>("compileStubRoots") {
    source(file("installer/compatibility/LocalStubRoots.java"))
    classpath = configurations.compileClasspath.get()
    destinationDirectory.set(layout.buildDirectory.dir("compatibility/sdk"))
    javaCompiler.set(javaToolchains.compilerFor { languageVersion.set(JavaLanguageVersion.of(21)) })
    options.release.set(21)
    options.isDebug = false
    options.compilerArgs.add("-proc:none")
}
val stubRoots = compileStubRoots.flatMap { it.destinationDirectory.file("com/jetbrains/python/sdk/LocalStubRoots.class") }

fun prepareRuntime(task: String, original: FileCollection, output: Provider<RegularFile>,
                   helper: Provider<RegularFile>? = null) = tasks.register<Exec>(task) {
    val asm = sdkDirectory.map { it.resolve("lib/util-8.jar") }
    val source = file("installer/compatibility/PatchRuntime.java")
    val launcher = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }
    inputs.files(original)
    inputs.file(asm)
    inputs.file(source)
    if (helper != null) inputs.file(helper)
    outputs.file(output)
    doFirst {
        val result = output.get().asFile
        result.parentFile.mkdirs()
        check(!result.exists() || result.delete()) { "Cannot replace generated runtime" }
        commandLine(launcher.get().executablePath.asFile, "--class-path", asm.get(),
            source, original.singleFile, result)
        if (helper != null) args(helper.get().asFile)
    }
}

val preparePythonRuntime = prepareRuntime("preparePythonRuntime",
    configurations.compileClasspath.get().filter { it.name == "python-ce.jar" }, pythonRuntimeJar, stubRoots)
// Only standalone packages alter the platform. Keep the development SDK intact.
val prepareGitRuntime = prepareRuntime("prepareGitRuntime",
    files(sdkDirectory.map { it.resolve("plugins/vcs-git/lib/vcs-git.jar") }), gitRuntimeJar)
val prepareClientRuntime = prepareRuntime("prepareClientRuntime",
    files(sdkDirectory.map { it.resolve("lib/app-client.jar") }), clientRuntimeJar)

tasks.test {
    dependsOn(preparePythonRuntime)
    inputs.file(pythonRuntimeJar)
    doFirst {
        classpath = files(pythonRuntimeJar) + classpath.filter { it.name != "python-ce.jar" }
    }
}

val prepareBranding = tasks.register<Exec>("prepareBranding") {
    inputs.dir("installer/branding")
    inputs.file("tools/branding.py")
    inputs.file(sdkDirectory.map { it.resolve("product-info.json") })
    inputs.file(sdkDirectory.map { it.resolve("lib/app.jar") })
    inputs.property("platformBuild", providers.gradleProperty("platformBuild"))
    outputs.dir(brandingOutput)
    doFirst {
        commandLine(providers.gradleProperty("pythonCommand").orElse(providers.environmentVariable("PYTHON")).orElse("python").get(), "tools/branding.py",
            "--sdk", sdkDirectory.get().absolutePath, "--assets", "installer/branding",
            "--output", brandingOutput.get().asFile.absolutePath,
            "--build", providers.gradleProperty("platformBuild").get())
    }
}
val brandingJar = tasks.register<Jar>("brandingJar") {
    dependsOn(prepareBranding)
    archiveBaseName.set("karyoforge-branding")
    destinationDirectory.set(layout.buildDirectory.dir("branding"))
    from(brandingOutput) {
        include("idea/IdeaApplicationInfo.xml", "branding-manifest.json", "consents-OpenKaryon.json", "karyoforge.svg",
            "karyoforge_16.svg", "karyoforge.ico", "karyoforge_logo.png", "karyoforge_logo@2x.png")
    }
    from(files("LICENSE", "NOTICE")) { into("META-INF") }
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

developmentIde {
    dependsOn(brandingJar)
    systemProperty("intellij.platform.load.app.info.from.resources", "true")
    systemProperty("idea.reset.classpath.from.manifest", "false")
    doFirst {
        classpath = files(brandingJar.flatMap { it.archiveFile }) + classpath
    }
}

tasks.register<JavaExec>("verifyBranding") {
    dependsOn(brandingJar, tasks.testClasses)
    mainClass.set("org.openkaryon.karyoforge.branding.BrandingProbe")
    classpath = files(brandingJar.flatMap { it.archiveFile }) + sourceSets.test.get().runtimeClasspath +
        files(sdkDirectory.map { fileTree(it.resolve("lib")) { include("*.jar") } })
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) })
    systemProperty("java.awt.headless", "true")
    systemProperty("idea.platform.prefix", "Idea")
    systemProperty("intellij.platform.load.app.info.from.resources", "true")
    doFirst {
        systemProperty("idea.home.path", sdkDirectory.get().absolutePath)
    }
    val consentProfile = layout.buildDirectory.dir("branding/probe-profile").get().asFile
    environment("APPDATA", consentProfile.resolve("roaming").absolutePath)
    environment("LOCALAPPDATA", consentProfile.resolve("local").absolutePath)
    args(providers.gradleProperty("platformBuild").get())
}

val distributionInputs = layout.buildDirectory.file("distribution-inputs.json")
val distributionInputsTask = tasks.register("prepareDistributionInputs") {
    dependsOn(tasks.named("buildPlugin"), tasks.named("verifyPluginStructure"), brandingJar, preparePythonRuntime, prepareClientRuntime, prepareGitRuntime)
    outputs.file(distributionInputs)
    // Record resolved inputs on every invocation; paths stay in ignored build output.
    outputs.upToDateWhen { false }
    doLast {
        val cache = gradle.gradleUserHomeDir.resolve("caches/modules-2/files-2.1")
        val platformVersion = providers.gradleProperty("platformVersion").get()
        val pythonVersion = providers.gradleProperty("pythonPluginVersion").get()
        val source = productDigest()
        check(sourceStamp.get().asFile.readText().trim() == source) { "Product sources changed during build" }
        val data = mapOf(
            "schemaVersion" to 1,
            "sourceSha256" to source,
            "pluginSha256" to digestOf(tasks.named<Zip>("buildPlugin").get().archiveFile.get().asFile),
            "brandingSha256" to digestOf(brandingJar.get().archiveFile.get().asFile),
            "pythonRuntimeSha256" to digestOf(pythonRuntimeJar.get().asFile),
            "pluginVersion" to project.version.toString(),
            "platformVersion" to platformVersion,
            "platformBuild" to providers.gradleProperty("platformBuild").get(),
            "pythonPluginVersion" to pythonVersion,
            "pluginArchive" to tasks.named<Zip>("buildPlugin").get().archiveFile.get().asFile.absolutePath,
            "gitRuntimeJar" to gitRuntimeJar.get().asFile.absolutePath,
            "clientRuntimeJar" to clientRuntimeJar.get().asFile.absolutePath,
            "pythonRuntimeJar" to pythonRuntimeJar.get().asFile.absolutePath,
            "brandingArchive" to brandingJar.get().archiveFile.get().asFile.absolutePath,
            "platformArchives" to fileTree(cache.resolve("idea/ideaIC/$platformVersion")) { include("**/*.zip") }.files.map { it.absolutePath },
            "linuxPlatformArchives" to fileTree(cache.resolve("idea/ideaIC/$platformVersion")) { include("**/*.tar.gz") }.files.map { it.absolutePath },
            "pythonArchives" to fileTree(cache.resolve("com.jetbrains.plugins/PythonCore/$pythonVersion")) { include("**/*.zip") }.files.map { it.absolutePath },
        )
        distributionInputs.get().asFile.apply {
            parentFile.mkdirs()
            writeText(JsonOutput.prettyPrint(JsonOutput.toJson(data)) + "\n")
        }
    }
}
// Export only external test libraries. All IDE and plugin classes must come from the package.
tasks.register<Sync>("prepareAcceptanceLibraries") {
    val modules = gradle.gradleUserHomeDir.resolve("caches/modules-2/files-2.1")
    from(provider { tasks.test.get().classpath.files.filter { it.isFile && it.startsWith(modules) } }) {
        include("test-framework*.jar", "tests-bootstrap-*.jar", "junit-*.jar", "hamcrest-core-*.jar",
            "assertj-core-*.jar", "annotations-*.jar", "byte-buddy-*.jar", "opentest4j-*.jar", "jbr-api-*.jar",
            "jackson-*.jar", "httpclient-*.jar", "httpcore-*.jar", "httpmime-*.jar", "commons-logging-*.jar",
            "kotlinx-collections-immutable-jvm-*.jar")
    }
    into(layout.buildDirectory.dir("acceptance-libs"))
}

val stageWindows = tasks.register<Exec>("stageWindows") {
    dependsOn(distributionInputsTask)
    inputs.file(distributionInputs)
    inputs.file(gitRuntimeJar)
    inputs.file(clientRuntimeJar)
    inputs.file(pythonRuntimeJar)
    inputs.files("tools/windows_distribution.py", "tools/distribution_support.py", "installer/python/skeleton_cache.py")
    inputs.file("installer/windows-artifacts.json")
    inputs.file(tasks.named<Zip>("buildPlugin").flatMap { it.archiveFile })
    inputs.file(brandingJar.flatMap { it.archiveFile })
    outputs.dir(layout.buildDirectory.dir("windows/app"))
    doFirst {
        commandLine(providers.gradleProperty("pythonCommand").orElse("python").get(),
            "tools/windows_distribution.py", "stage", "--inputs", distributionInputs.get().asFile.absolutePath)
    }
}
for ((taskName, mode) in listOf("packageWindows" to "installer", "zipWindows" to "zip", "verifyWindows" to "verify")) {
    tasks.register<Exec>(taskName) {
        dependsOn(stageWindows)
        doFirst {
            commandLine(providers.gradleProperty("pythonCommand").orElse("python").get(),
                "tools/windows_distribution.py", mode, "--inputs", distributionInputs.get().asFile.absolutePath)
        }
    }
}

for ((taskName, mode) in listOf("packageLinux" to "package", "verifyLinuxPackage" to "verify")) {
    tasks.register<Exec>(taskName) {
        dependsOn(distributionInputsTask)
        doFirst {
            commandLine(providers.gradleProperty("pythonCommand").orElse("python").get(),
                "tools/linux_distribution.py", mode, "--inputs", distributionInputs.get().asFile.absolutePath)
        }
    }
}

val notebookWheelLock = layout.projectDirectory.file("tools/notebook-test-wheels.json")
val notebookFixtureDirectory = layout.buildDirectory.dir(providers.fileContents(notebookWheelLock).asBytes.map { bytes ->
    val lockId = MessageDigest.getInstance("SHA-256").digest(bytes).take(8).joinToString("") { "%02x".format(it) }
    "notebook-fixtures/$lockId"
})
val prepareNotebookFixtures = tasks.register<Exec>("prepareNotebookFixtures") {
    inputs.files("tools/notebook_fixtures.py", notebookWheelLock)
    outputs.dir(notebookFixtureDirectory)
    doFirst { commandLine(providers.gradleProperty("pythonCommand").orElse("python").get(), "tools/notebook_fixtures.py", "--prepare",
            "--fixtures", notebookFixtureDirectory.get().asFile.absolutePath) }
}

val prepareUiFixtures = tasks.register<Exec>("prepareUiFixtures") {
    inputs.files("tools/gui_fixtures.py", "tools/python-test-requirements.txt", "src/test/resources/python/local_build_backend.py")
    outputs.dir(layout.buildDirectory.dir("ui-test-fixtures"))
    doFirst { commandLine(providers.gradleProperty("pythonCommand").orElse("python").get(), "tools/gui_fixtures.py") }
}

tasks.register<Sync>("uiTestBundle") {
    description = "Compile the VM-only GUI suite and its isolated test runtime; do not launch an IDE locally."
    val gui = sourceSets["uiTest"]
    dependsOn(gui.classesTaskName, prepareUiFixtures, prepareNotebookFixtures)
    into(layout.buildDirectory.dir("ui-test-bundle"))
    from(gui.runtimeClasspath.filter { it.isFile && it.name.endsWith(".jar") }) { into("runtime") }
    from(gui.output) { into("classes") }
    // Driver's server bridge is installed only into each owned GUI test profile.
    from(sdkDirectory.map { it.resolve("plugins/performanceTesting") }) { into("test-plugins/performanceTesting") }
    if (providers.gradleProperty("rEditorGuiTests").map(String::toBoolean).getOrElse(false)) {
        from(configurations.named("intellijPlatformPlugin")) {
            include("r-plugin/**")
            into("test-plugins")
        }
    }
    val rScriptRuntime = providers.gradleProperty("rScriptGuiRuntimeDirectory").orNull
    if (!rScriptRuntime.isNullOrBlank()) {
        val runtime = file(rScriptRuntime)
        require(runtime.resolve("bin/x64/Rscript.exe").isFile && runtime.resolve("library/base").isDirectory) {
            "Provide an extracted Windows R runtime with -PrScriptGuiRuntimeDirectory."
        }
        from(runtime) {
            include("bin/**", "etc/**", "library/**", "share/**", "COPYING")
            into("fixtures/r-runtime")
        }
    }
    val nextflowServerJar = providers.gradleProperty("nextflowServerJar").orNull
    val goToolchain = providers.gradleProperty("goGuiToolchainDirectory").orNull
    val csharpDotnet = providers.gradleProperty("csharpGuiDotnetDirectory").orNull
    val fortlsSitePackages = providers.gradleProperty("fortlsGuiSitePackages").orNull
    val wdlServer = providers.gradleProperty("sprocketExecutable").orNull
    val bentenRuntime = providers.gradleProperty("bentenGuiRuntimeDirectory").orNull
    val haskellRuntime = providers.gradleProperty("haskellGuiServerDirectory").orNull
    val juliaRuntime = providers.gradleProperty("juliaGuiRuntimeDirectory").orNull
    val m68kServer = providers.gradleProperty("m68kServerEntryPoint").orNull
    if (providers.gradleProperty("projectSetupGuiTests").map(String::toBoolean).getOrElse(false) ||
            !nextflowServerJar.isNullOrBlank() || !goToolchain.isNullOrBlank() ||
            !csharpDotnet.isNullOrBlank() || !m68kServer.isNullOrBlank() ||
            !fortlsSitePackages.isNullOrBlank() || !wdlServer.isNullOrBlank() ||
            !bentenRuntime.isNullOrBlank() || !juliaRuntime.isNullOrBlank() || !haskellRuntime.isNullOrBlank()) {
        from(configurations.named("intellijPlatformPlugin")) {
            include("lsp4ij/**")
            into("test-plugins")
        }
    }
    if (!nextflowServerJar.isNullOrBlank()) {
        from(file(nextflowServerJar)) {
            into("fixtures/nextflow")
            rename { "server.jar" }
        }
    }
    if (!goToolchain.isNullOrBlank()) {
        val root = file(goToolchain)
        val gopls = providers.gradleProperty("goplsExecutable").orNull?.let(::file)
        require(root.resolve("bin/go.exe").isFile && gopls?.isFile == true) {
            "Provide a Windows Go toolchain and gopls with -PgoGuiToolchainDirectory and -PgoplsExecutable."
        }
        from(root) {
            include("bin/**", "pkg/**", "src/**", "lib/**", "go.env", "VERSION", "LICENSE", "PATENTS")
            into("fixtures/go/toolchain")
        }
        from(gopls) {
            into("fixtures/go")
            rename { "gopls.exe" }
        }
    }
    if (!csharpDotnet.isNullOrBlank()) {
        val dotnet = file(csharpDotnet)
        val server = providers.gradleProperty("csharpGuiToolDirectory").orNull?.let(::file)
        val managedServer = server?.let {
            fileTree(it) {
                include(".store/csharp-ls/*/csharp-ls/*/tools/*/any/CSharpLanguageServer.dll")
            }.files.singleOrNull()?.parentFile
        }
        require(dotnet.resolve("dotnet.exe").isFile && managedServer != null) {
            "Provide the Windows .NET SDK and csharp-ls tool directories for the C# GUI test."
        }
        from(dotnet) {
            include("dotnet.exe", "host/**", "sdk/**", "sdk-manifests/**", "templates/**",
                "packs/Microsoft.*.App.Ref/**", "packs/Microsoft.NETCore.App.Host.win-x64/**",
                "shared/Microsoft.NETCore.App/**", "LICENSE.txt", "ThirdPartyNotices.txt")
            exclude("sdk/*/DotnetTools/**", "packs/Microsoft.AspNetCore.App.Ref/*/analyzers/**",
                "packs/Microsoft.WindowsDesktop.App.Ref/*/analyzers/**")
            into("fixtures/csharp/dotnet")
        }
        from(managedServer) { into("fixtures/csharp/server") }
    }
    if (!m68kServer.isNullOrBlank()) {
        val entryPoint = file(m68kServer)
        val node = providers.gradleProperty("m68kNodeExecutable").orNull?.let(::file)
        val modules = entryPoint.parentFile.parentFile
        require(node?.isFile == true && modules.name == "node_modules" &&
                entryPoint == modules.resolve("m68k-lsp-server/cli.js") && entryPoint.isFile) {
            "Provide a Windows Node executable and the installed node_modules/m68k-lsp-server/cli.js."
        }
        from(node) { into("fixtures/m68k"); rename { "node.exe" } }
        from(modules) {
            exclude(".bin/**")
            into("fixtures/m68k/node_modules")
        }
    }
    if (!fortlsSitePackages.isNullOrBlank()) {
        val packages = file(fortlsSitePackages)
        require(listOf("fortls/__main__.py", "json5/__init__.py", "packaging/__init__.py").all { packages.resolve(it).isFile }) {
            "Select the site-packages directory from the installed fortls environment."
        }
        from(packages) {
            include("fortls/**", "fortls-*.dist-info/**", "json5/**", "json5-*.dist-info/**",
                "packaging/**", "packaging-*.dist-info/**")
            exclude("**/__pycache__/**", "**/*.pyc", "**/direct_url.json")
            into("fixtures/fortls")
        }
    }
    if (!haskellRuntime.isNullOrBlank()) {
        val server = file(haskellRuntime)
        val ghc = providers.gradleProperty("haskellGhcDirectory").orNull?.let(::file)
        require(server.resolve("haskell-language-server-wrapper.exe").isFile &&
                server.listFiles().orEmpty().any { it.isFile && it.name.matches(Regex("haskell-language-server-[0-9.]+[.]exe")) } &&
                ghc?.resolve("bin/ghc.exe")?.isFile == true) {
            "Provide the Windows HLS wrapper, a versioned HLS server and the matching GHC directory."
        }
        from(server) {
            include("haskell-language-server-*.exe", "LICENSE*")
            into("fixtures/haskell/hls")
        }
        from(ghc) {
            exclude("doc/**", "lib/doc/**")
            into("fixtures/haskell/ghc")
        }
    }
    if (!juliaRuntime.isNullOrBlank()) {
        val runtime = file(juliaRuntime)
        val environment = providers.gradleProperty("juliaServerProject").orNull?.let(::file)
        val depot = providers.gradleProperty("juliaDepot").orNull?.let(::file)
        require(runtime.resolve("bin/julia.exe").isFile &&
                environment?.resolve("Project.toml")?.isFile == true &&
                environment.resolve("Manifest.toml").isFile &&
                depot?.resolve("packages/LanguageServer")?.isDirectory == true) {
            "Provide the Windows Julia runtime, LanguageServer environment and installed depot."
        }
        from(runtime) {
            exclude("share/doc/**", "share/julia/test/**", "share/julia/stdlib/*/*/test/**")
            into("fixtures/julia/runtime")
        }
        from(environment) {
            include("Project.toml", "Manifest.toml", "LocalPreferences.toml")
            into("fixtures/julia/server-project")
        }
        from(depot) {
            include("packages/**", "artifacts/**")
            into("fixtures/julia/depot")
        }
    }
    if (!bentenRuntime.isNullOrBlank()) {
        val runtime = file(bentenRuntime)
        require(runtime.resolve("python.exe").isFile && runtime.resolve("packages/benten/__main__.py").isFile) {
            "Provide a self-contained Windows Python runtime with Benten for -PbentenGuiRuntimeDirectory."
        }
        from(runtime) {
            exclude("**/__pycache__/**", "**/*.pyc")
            into("fixtures/cwl")
        }
    }
    if (!wdlServer.isNullOrBlank()) {
        val executable = file(wdlServer)
        require(executable.isFile) { "Supply an installed Windows Sprocket executable for the WDL GUI test." }
        from(executable) {
            into("fixtures/wdl")
            rename { "sprocket.exe" }
        }
    }
    from("uitest") { include("*.ps1") }
    from(layout.buildDirectory.dir("ui-test-fixtures")) { into("fixtures") }
    val sqliteDriver = providers.gradleProperty("sqliteDriver").orNull
    if (!sqliteDriver.isNullOrBlank()) {
        from(file(sqliteDriver)) { into("fixtures/sqlite"); rename { "driver.jar" } }
    }
    from(notebookFixtureDirectory) { into("notebook-fixtures") }
}
