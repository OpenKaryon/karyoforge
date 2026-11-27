package org.openkaryon.karyoforge.run

import com.google.gson.JsonParser
import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.util.execution.ParametersListUtil
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

internal data class EnvironmentCandidate(val kind: RunEnvironmentKind, val path: Path, val manager: String) {
    override fun toString() = "$kind — $path"
}

internal data class EnvironmentInventory(val candidates: List<EnvironmentCandidate>, val problems: List<String>)

internal object RunEnvironmentDiscovery {
    private val excluded = setOf(".git", ".gradle", ".intellijPlatform", "node_modules", "build", "__pycache__")

    fun discover(
        directory: Path, kind: RunEnvironmentKind, manager: String,
        variables: Map<String, String>, inheritEnvironment: Boolean
    ): EnvironmentInventory {
        if (!Files.isDirectory(directory)) return EnvironmentInventory(emptyList(), listOf("Working directory does not exist."))
        val found = linkedMapOf<Pair<RunEnvironmentKind, Path>, EnvironmentCandidate>()
        val problems = mutableListOf<String>()
        fun add(candidateKind: RunEnvironmentKind, path: Path, command: String = "") {
            val normalized = path.toAbsolutePath().normalize()
            found[candidateKind to normalized] = EnvironmentCandidate(candidateKind, normalized, command)
        }

        try {
            Files.walkFileTree(directory, emptySet(), 3, object : SimpleFileVisitor<Path>() {
                private var visited = 0
                override fun preVisitDirectory(path: Path, attributes: BasicFileAttributes): FileVisitResult {
                    ProgressManager.checkCanceled()
                    if (++visited > 1024) {
                        problems += "Project discovery stopped after 1024 directories; enter deeper paths manually."
                        return FileVisitResult.TERMINATE
                    }
                    if (path != directory && (attributes.isOther || path.fileName.toString() in excluded)) {
                        return FileVisitResult.SKIP_SUBTREE
                    }
                    if (Files.isRegularFile(path.resolve("pyvenv.cfg"))) {
                        add(RunEnvironmentKind.VENV, path)
                        return FileVisitResult.SKIP_SUBTREE
                    }
                    if (Files.isDirectory(path.resolve("conda-meta"))) {
                        add(if (kind.isCondaFamily()) kind else RunEnvironmentKind.CONDA, path, manager)
                        return FileVisitResult.SKIP_SUBTREE
                    }
                    if (Files.isRegularFile(path.resolve("renv.lock"))) {
                        add(RunEnvironmentKind.RENV, path)
                        if (path != directory) return FileVisitResult.SKIP_SUBTREE
                    }
                    return if (path != directory && path.fileName.toString() == "renv") FileVisitResult.SKIP_SUBTREE
                        else FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(path: Path, exception: IOException): FileVisitResult {
                    ProgressManager.checkCanceled()
                    problems += "Cannot read $path: ${exception.message}"
                    return FileVisitResult.CONTINUE
                }
            })
        } catch (exception: IOException) {
            problems += "Project discovery: ${exception.message}"
        }

        if (kind.isCondaFamily() && manager.isNotBlank()) {
            try {
                val argv = ParametersListUtil.parse(manager, false, false, true)
                require(argv.isNotEmpty() && argv.first().isNotBlank()) { "Enter an environment manager command." }
                val command = GeneralCommandLine(argv + listOf("env", "list", "--json"))
                    .withWorkingDirectory(directory).withEnvironment(variables)
                    .withParentEnvironmentType(if (inheritEnvironment) GeneralCommandLine.ParentEnvironmentType.CONSOLE
                        else GeneralCommandLine.ParentEnvironmentType.NONE)
                if (Path.of(argv.first()).parent != null) command.exePath = directory.resolve(argv.first()).normalize().toString()
                val handler = CapturingProcessHandler(command).apply { setShouldDestroyProcessRecursively(true) }
                val indicator = ProgressManager.getInstance().progressIndicator ?: EmptyProgressIndicator()
                val output = handler.runProcessWithProgressIndicator(indicator, 10_000, true)
                indicator.checkCanceled()
                when {
                    output.isCancelled -> throw ProcessCanceledException()
                    output.isTimeout -> problems += "Environment manager did not answer within 10 seconds."
                    output.exitCode != 0 -> problems += "Environment manager failed: ${output.stderr.trim()}"
                    else -> {
                        val json = JsonParser.parseString(output.stdout).asJsonObject
                        val prefixes = json.getAsJsonArray("envs")
                        if (prefixes == null) problems += "Environment manager response has no envs array."
                        else for (entry in prefixes) {
                            indicator.checkCanceled()
                            val path = directory.resolve(entry.asString).normalize()
                            if (Files.isDirectory(path.resolve("conda-meta"))) add(kind, path, manager)
                            else if (!Files.isDirectory(path)) problems += "Listed environment does not exist: $path"
                        }
                    }
                }
            } catch (exception: ProcessCanceledException) {
                throw exception
            } catch (exception: ExecutionException) {
                problems += "Environment manager query: ${exception.message}"
            } catch (exception: RuntimeException) {
                problems += "Environment manager query: ${exception.message}"
            }
        }
        return EnvironmentInventory(found.values.toList(), problems.toList())
    }
}
