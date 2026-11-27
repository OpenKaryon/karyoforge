package org.openkaryon.karyoforge.run

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.KillableProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.util.Key
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

internal data class EngineResult(val exitCode: Int, val timedOut: Boolean, val pid: Long, val stdout: String, val stderr: String)

internal object OwnedContainerEngine {
    private val reserve = TimeUnit.MILLISECONDS.toNanos(1_500)

    fun capture(command: GeneralCommandLine, deadline: Long): EngineResult {
        val available = deadline - System.nanoTime() - reserve
        if (available <= 0) throw IOException("Owned container command deadline reached.")
        val process = command.createProcess()
        val out = readBounded(process.inputStream)
        val err = readBounded(process.errorStream)
        var interrupted = false
        try {
            process.outputStream.close()
            val finished = try {
                process.waitFor(minOf(TimeUnit.SECONDS.toNanos(5), available), TimeUnit.NANOSECONDS)
            } catch (failure: InterruptedException) {
                interrupted = true
                throw IOException("Owned container command interrupted.", failure)
            } finally {
                if (process.isAlive) {
                    val children = process.descendants().toList()
                    children.forEach { it.destroyForcibly() }
                    process.destroyForcibly()
                    try {
                        if (!process.waitFor(maxOf(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)) {
                            throw IOException("Owned engine PID ${process.pid()} did not exit within its deadline.")
                        }
                    } catch (failure: InterruptedException) {
                        interrupted = true
                        throw IOException("Owned engine exit barrier interrupted.", failure)
                    }
                }
            }
            fun text(future: CompletableFuture<String>): String = try {
                future.get(minOf(TimeUnit.MILLISECONDS.toNanos(500), maxOf(1, deadline - System.nanoTime())), TimeUnit.NANOSECONDS)
            } catch (error: InterruptedException) {
                interrupted = true
                throw IOException("Owned command output collection interrupted.", error)
            } catch (error: Exception) {
                throw IOException("Owned command output did not close within its bounded drain deadline.", error)
            }
            return EngineResult(process.exitValue(), !finished, process.pid(), text(out), text(err))
        } finally {
            Thread.ofVirtual().name("KaryoForge owned engine pipe closure").start {
                runCatching { process.inputStream.close() }
                runCatching { process.errorStream.close() }
            }
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    private fun readBounded(stream: InputStream): CompletableFuture<String> {
        val result = CompletableFuture<String>()
        Thread.ofVirtual().name("KaryoForge owned engine output").start {
            try {
                val bytes = ByteArrayOutputStream(4096)
                val buffer = ByteArray(8192)
                stream.use {
                    while (true) {
                        val read = it.read(buffer)
                        if (read < 0) break
                        val keep = minOf(read, 4096 - bytes.size())
                        if (keep > 0) bytes.write(buffer, 0, keep)
                    }
                }
                result.complete(bytes.toString(StandardCharsets.UTF_8))
            } catch (error: Exception) { result.completeExceptionally(error) }
        }
        return result
    }

    fun absent(result: EngineResult, name: String): Boolean {
        if (result.timedOut || result.exitCode == 0) return false
        val exact = Regex.escape(name)
        return Regex("(?im)No such (?:container|object):\\s*[\"']?$exact[\"']?(?:\\s|$)").containsMatchIn(result.stderr) ||
            Regex("(?im)no container with (?:name or ID|ID or name)\\s+[\"']?$exact[\"']?\\s+found:\\s+no such container(?:\\s|$)")
                .containsMatchIn(result.stderr)
    }

    fun owned(plan: ScriptRunPlan, deadline: Long): Boolean {
        val result = run(plan, deadline, listOf("inspect", "--format", "{{ index .Config.Labels \"org.openkaryon.karyoforge.run\" }}", plan.containerName))
        if (absent(result, plan.containerName)) return false
        if (result.timedOut || result.exitCode != 0) throw IOException("Cannot inspect owned container: ${safe(result.stderr)}")
        if (result.stdout.trim() != plan.owner) throw IOException("Container owner differs; refusing to modify ${plan.containerName}.")
        return true
    }

    fun run(plan: ScriptRunPlan, deadline: Long, arguments: List<String>): EngineResult {
        val command = GeneralCommandLine(plan.engine + arguments).withEnvironment(plan.command.environment)
            .withParentEnvironmentType(plan.command.parentEnvironmentType).withCharset(StandardCharsets.UTF_8)
        plan.command.workDirectory?.let { command.withWorkDirectory(it) }
        return capture(command, deadline)
    }

    fun removeOwned(plan: ScriptRunPlan) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        var failure: Exception? = null
        for (attempt in 0..4) {
            try {
                if (owned(plan, deadline)) {
                    val removed = run(plan, deadline, listOf("rm", "--force", plan.containerName))
                    if (removed.timedOut || (removed.exitCode != 0 && !absent(removed, plan.containerName))) {
                        throw IOException("Owned container removal failed: ${safe(removed.stderr)}")
                    }
                    if (owned(plan, deadline)) throw IOException("Owned container removal has not finished.")
                }
                failure = null
            } catch (error: Exception) {
                failure = error
            }
            if (attempt < 4) {
                val wait = minOf(TimeUnit.MILLISECONDS.toNanos(250L shl attempt), maxOf(0, deadline - System.nanoTime()))
                try { TimeUnit.NANOSECONDS.sleep(wait) }
                catch (error: InterruptedException) { Thread.currentThread().interrupt(); throw IOException("Owned container cleanup interrupted.", error) }
            }
        }
        failure?.let { throw IOException("Cannot confirm removal of ${plan.containerName}: ${safe(it.message)}", it) }
    }

    fun safe(text: String?): String {
        var value = text.orEmpty()
        value = Regex("(?i)([?&](?:token|access_token|auth|key|api_key|apikey|password)=)[^&\\s\"'<>]*")
            .replace(value) { it.groupValues[1] + "[redacted]" }
        value = Regex("(?i)((?:Authorization|Cookie|Set-Cookie)\\s*[:=]\\s*)[^\\r\\n]+")
            .replace(value) { it.groupValues[1] + "[redacted]" }
        value = Regex("([A-Za-z][A-Za-z0-9+.-]*://)[^/\\s@]+@")
            .replace(value) { it.groupValues[1] + "[redacted]@" }
        value = Regex("(?i)((?:token|access[_-]?token|password|secret|api[_-]?key)[\"']?\\s*[:=]\\s*)(?:\"[^\"]*\"|'[^']*'|[^\\s,;]+)")
            .replace(value) { it.groupValues[1] + "[redacted]" }
        return value.filter { it >= ' ' || it == '\n' || it == '\t' }.take(4096)
    }
}

internal class OwnedContainerProcessHandler(private val plan: ScriptRunPlan) : KillableProcessHandler(plan.command) {
    private val cleanup = CompletableFuture<Void>()

    init {
        setShouldKillProcessSoftly(false)
        setShouldDestroyProcessRecursively(true)
        putUserData(CONTAINER_NAME, plan.containerName)
        putUserData(CONTAINER_CLEANUP, cleanup)
        addProcessListener(object : ProcessListener {
            override fun processTerminated(event: ProcessEvent) {
                Thread.ofVirtual().name("KaryoForge owned container cleanup").start {
                    try {
                        OwnedContainerEngine.removeOwned(plan)
                        cleanup.complete(null)
                    } catch (error: Exception) {
                        warning("Owned container cleanup failed: ${OwnedContainerEngine.safe(error.message)}")
                        cleanup.completeExceptionally(error)
                    }
                }
            }
        })
    }

    override fun destroyProcessImpl() {
        Thread.ofVirtual().name("KaryoForge container Stop").start {
            try {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12)
                if (OwnedContainerEngine.owned(plan, deadline)) {
                    val stopped = OwnedContainerEngine.run(plan, deadline, listOf("stop", "--time", "2", plan.containerName))
                    if (stopped.timedOut || (stopped.exitCode != 0 && !OwnedContainerEngine.absent(stopped, plan.containerName))) {
                        throw IOException("Owned container Stop failed: ${OwnedContainerEngine.safe(stopped.stderr)}")
                    }
                }
            } catch (error: Exception) { warning(OwnedContainerEngine.safe(error.message)) }
            finally { super.destroyProcessImpl() }
        }
    }

    override fun killProcess() {
        Thread.ofVirtual().name("KaryoForge container Kill").start {
            try {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12)
                if (OwnedContainerEngine.owned(plan, deadline)) {
                    OwnedContainerEngine.run(plan, deadline, listOf("rm", "--force", plan.containerName))
                }
            } catch (error: Exception) { warning(OwnedContainerEngine.safe(error.message)) }
            finally { super.killProcess() }
        }
    }

    private fun warning(message: String) {
        val text = "KaryoForge: $message"
        LOG.warn(text)
        notifyTextAvailable(text + "\n", ProcessOutputTypes.STDERR)
    }

    companion object {
        private val LOG = Logger.getInstance(OwnedContainerProcessHandler::class.java)
        @JvmField val CONTAINER_NAME: Key<String> = Key.create("org.openkaryon.karyoforge.container.name")
        @JvmField val CONTAINER_CLEANUP: Key<CompletableFuture<Void>> = Key.create("org.openkaryon.karyoforge.container.cleanup")
    }
}
