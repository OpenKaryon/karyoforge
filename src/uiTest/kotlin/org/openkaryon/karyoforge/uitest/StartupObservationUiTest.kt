package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.service
import com.intellij.driver.sdk.DumbService
import com.intellij.driver.sdk.getOpenProjects
import com.intellij.driver.sdk.ui.components.common.projectIdeFrame
import com.intellij.driver.sdk.ui.ui
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import jdk.jfr.consumer.RecordingFile
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

/** Instrumented observations, never a performance threshold or an OS-cache-flush claim. */
class StartupObservationUiTest {
    private fun ownedIde(): ProcessHandle {
        val expected = Path.of(System.getProperty("karyoforge.ui.ide")).resolve("bin/karyoforge.exe").normalize()
        val found = ProcessHandle.current().descendants().use { stream ->
            stream.filter { candidate ->
                candidate.info().command().map { Path.of(it).normalize() == expected }.orElse(false)
            }.toList()
        }
        assertEquals(1, found.size, "Exactly one native IDE launcher belongs to this runner")
        return found.single()
    }

    private fun snapshot(process: ProcessHandle, target: Path) {
        val expected = process.info().command().orElseThrow().replace("'", "''")
        val started = process.info().startInstant().orElseThrow().toEpochMilli()
        val script = """
            ${'$'}ErrorActionPreference='Stop'
            ${'$'}ProgressPreference='SilentlyContinue'
            ${'$'}p=Get-Process -Id ${process.pid()} -ErrorAction Stop
            ${'$'}started=[DateTimeOffset]${'$'}p.StartTime.ToUniversalTime()
            if(${'$'}p.Path -ne '$expected' -or [Math]::Abs(${'$'}started.ToUnixTimeMilliseconds()-$started) -gt 1){throw 'Observed IDE identity changed'}
            [ordered]@{pid=${'$'}p.Id;startedEpochMs=${'$'}started.ToUnixTimeMilliseconds();sampledEpochMs=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds();workingSetBytes=${'$'}p.WorkingSet64;privateBytes=${'$'}p.PrivateMemorySize64;cpuMilliseconds=${'$'}p.TotalProcessorTime.TotalMilliseconds;logicalProcessors=[Environment]::ProcessorCount}|ConvertTo-Json -Compress
        """.trimIndent()
        val encoded = Base64.getEncoder().encodeToString(script.toByteArray(StandardCharsets.UTF_16LE))
        val child = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-EncodedCommand", encoded)
            .redirectErrorStream(true).redirectOutput(target.toFile()).start()
        try {
            assertTrue(child.waitFor(15, TimeUnit.SECONDS), "The owned PID snapshot finishes within its observation budget")
            assertEquals(0, child.exitValue(), "Only the identified IDE process may supply resource observations")
            val json = Files.readString(target).trim()
            assertTrue(json.startsWith("{") && json.endsWith("}"), "The resource snapshot contains only JSON")
        } finally {
            if (child.isAlive) child.destroyForcibly()
        }
    }

    @Test fun freshProfileAndSameProfileRestartRecordActualReadyAndIdleResources() {
        val project = VmIde.project("startup observation")
        Files.delete(project.resolve("main.py"))
        project.resolve("notes.txt").writeText("Owned empty-workspace startup observation.\n")
        val observations = VmIde.root.resolve("results/observations/startup").createDirectories()
        val config = observations.resolve("startup.jfc")
        config.writeText("""
            <?xml version="1.0" encoding="UTF-8"?>
            <configuration version="2.0" label="Owned startup observation" description="Bounded JVM resource evidence" provider="OpenKaryon">
              <event name="jdk.JVMInformation"><setting name="enabled">true</setting><setting name="period">beginChunk</setting></event>
              <event name="jdk.CPULoad"><setting name="enabled">true</setting><setting name="period">1 s</setting></event>
              <event name="jdk.ProcessStart"><setting name="enabled">true</setting><setting name="stackTrace">true</setting></event>
              <event name="jdk.SocketRead"><setting name="enabled">true</setting><setting name="stackTrace">true</setting><setting name="threshold">0 ms</setting></event>
              <event name="jdk.SocketWrite"><setting name="enabled">true</setting><setting name="stackTrace">true</setting><setting name="threshold">0 ms</setting></event>
            </configuration>
        """.trimIndent())
        val recording = observations.resolve("pending.jfr")
        val context = VmIde.context("startup-observation", project)
        VmIde.usage(context)
        context.preserveSystemDir = true
        context.applyVMOptionsPatch {
            addLine("-XX:StartFlightRecording=name=usage,settings=$config,filename=$recording,dumponexit=true,maxsize=16m", null)
        }
        val cacheMarker = context.paths.systemDir.resolve(".owned-startup-observation")
        assertFalse(Files.exists(cacheMarker))
        for (phase in listOf("cold", "warm")) {
            if (phase == "warm") assertTrue(Files.isRegularFile(cacheMarker), "Warm startup reuses the exact native system directory")
            assertFalse(Files.exists(recording), "Each JVM writes a separate recording")
            var observed: ProcessHandle? = null
            var processStarted = Instant.EPOCH
            var ready = Instant.EPOCH
            var idleEnd = Instant.EPOCH
            context.runIdeWithDriver(runTimeout = 10.minutes).useDriverAndCloseIde {
                var quietSince = 0L
                awaitCondition("The observed frame has an initialized project and quiet indexing", 5.minutes) {
                    val current = getOpenProjects().singleOrNull()
                    if (current == null || !current.isInitialized() || service<DumbService>(current).isDumb()) {
                        quietSince = 0L; false
                    } else {
                        if (quietSince == 0L) quietSince = System.nanoTime()
                        System.nanoTime() - quietSince >= TimeUnit.SECONDS.toNanos(1)
                    }
                }
                ui.projectIdeFrame(getOpenProjects().single().getName()) { toFront() }
                ready = Instant.now()
                val process = ownedIde().also { observed = it }
                processStarted = process.info().startInstant().orElseThrow()
                snapshot(process, observations.resolve("$phase-ready.json"))
                Thread.sleep(10_000) // Bounded idle observation; no user action or external tool request.
                snapshot(process, observations.resolve("$phase-idle.json"))
                idleEnd = Instant.now()
            }
            val process = requireNotNull(observed)
            awaitCondition("The observed IDE closes before reading its completed recording", 1.minutes) { !process.isAlive }
            assertTrue(Files.isRegularFile(recording), "The actual IDE JVM dumped its JFR recording")
            assertTrue(Files.size(recording) in 1..32L * 1024 * 1024, "The recording remains bounded")
            val destination = observations.resolve("$phase.jfr")
            Files.move(recording, destination)
            val events = RecordingFile.readAllEvents(destination)
            val identity = events.firstOrNull { it.eventType.name == "jdk.JVMInformation" }
            assertNotNull(identity, "Actual JVM PID/start metadata accompanies each observation")
            val pid = identity!!.getValue<Any>("pid").toString().toLong()
            assertEquals(process.pid(), pid)
            val jvmStarted = identity.getInstant("jvmStartTime")
            assertTrue(jvmStarted.isBefore(ready))
            assertTrue(events.any { it.eventType.name == "jdk.CPULoad" }, "The JVM records real CPU samples")
            observations.resolve("$phase.properties").writeText(listOf(
                "schema=1", "phase=$phase", "pid=$pid", "processStarted=$processStarted", "jvmStarted=$jvmStarted", "ready=$ready", "idleEnd=$idleEnd",
                "readyDefinition=native frame present and project initialized with indexing quiet for one second",
                "coldDefinition=fresh owned IDE configuration and system directories; OS filesystem cache uncontrolled",
                "warmDefinition=same owned project configuration and native system directory",
                "heapMb=${System.getProperty("karyoforge.ui.ideMemoryMb")}", "instrumentation=JFR and test-only Driver bridge",
                "processEvidence=JVM ProcessStart events; native launches outside Java ProcessBuilder are not exhaustively traced"
            ).joinToString("\n", postfix = "\n"))
            if (phase == "cold") cacheMarker.writeText("Owned by this startup-observation run.\n")
        }
        VmIde.assertNoConsentCrash()
    }
}
