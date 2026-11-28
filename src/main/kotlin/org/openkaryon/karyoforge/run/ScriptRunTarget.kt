package org.openkaryon.karyoforge.run

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.components.PathMacroManager
import com.intellij.openapi.util.SystemInfo
import com.intellij.util.execution.ParametersListUtil
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import org.openkaryon.karyoforge.remote.SshExecutionPlan
import org.openkaryon.karyoforge.remote.SlurmExecutionPlan

internal enum class RunTargetKind(private val label: String) {
    LOCAL("Local"), DOCKER("Docker"), PODMAN("Podman"), APPTAINER("Apptainer"), SINGULARITY("Singularity"), SSH("SSH"), SLURM("Slurm");
    fun isOci() = this == DOCKER || this == PODMAN
    fun isSif() = this == APPTAINER || this == SINGULARITY
    fun isContainer() = isOci() || isSif()
    override fun toString() = label
}

internal data class ScriptRunPlan @JvmOverloads constructor(
    val command: GeneralCommandLine, val engine: List<String> = emptyList(),
    val containerName: String = "", val owner: String = "", val ssh: SshExecutionPlan? = null, val slurm: SlurmExecutionPlan? = null
)

internal object ScriptRunTarget {
    const val OWNER_LABEL = "org.openkaryon.karyoforge.run"
    const val ROOT = "/workspace"

    fun kind(options: ScriptRunOptions): RunTargetKind =
        requireNotNull(RunTargetKind.entries.find { it.name == options.runTarget }) { "Select a supported run target." }

    fun targetPath(text: String, work: Path): String = targetPath(text, work, ROOT)

    fun targetPath(text: String, work: Path, root: String): String {
        require(root.startsWith('/') && '\u0000' !in root) { "Choose an absolute POSIX target directory." }
        require('\u0000' !in text) { "Target paths cannot contain NUL." }
        if (SystemInfo.isWindows && text.startsWith("/")) return text
        val path = Path.of(text)
        val absolute = work.resolve(path).normalize()
        if (absolute.startsWith(work)) return root.trimEnd('/') + "/" + work.relativize(absolute).toString().replace('\\', '/')
        if (text.startsWith("/")) return text
        throw IllegalArgumentException("Selected target path is outside the selected working directory: $text")
    }

    fun wrap(command: GeneralCommandLine, options: ScriptRunOptions, macros: PathMacroManager, work: Path): ScriptRunPlan {
        val target = kind(options)
        if (target == RunTargetKind.LOCAL) return ScriptRunPlan(command)
        if (target == RunTargetKind.SSH || target == RunTargetKind.SLURM) {
            val context = SshRunTarget.context(options, macros)
            return if (target == RunTargetKind.SLURM) SlurmRunTarget.wrap(command, options, work, context)
                else SshRunTarget.wrap(command, options, work, context)
        }
        require(!target.isOci() || ',' !in work.toString()) { "Container bind paths containing commas are not supported by --mount." }
        val engine = ParametersListUtil.parse(macros.expandPath(options.containerRuntime.orEmpty()), false, false, true).toMutableList()
        require(engine.isNotEmpty() && engine.first().isNotBlank()) { "Enter the container runtime command." }
        val executable = engine.first()
        if ('/' in executable || (SystemInfo.isWindows && '\\' in executable)) {
            engine[0] = work.resolve(executable).normalize().also {
                require(Files.isRegularFile(it)) { "Container runtime does not exist: $it" }
            }.toString()
        }
        val image = macros.expandPath(options.containerImage.orEmpty().trim())
        require(image.isNotBlank() && !image.startsWith("-")) { "Choose an existing container image." }
        if (target.isSif()) {
            val argv = engine.drop(1) + SifRunTarget.arguments(command, options, macros, work, image)
            require(engine.none { '\u0000' in it } && argv.none { '\u0000' in it }) { "Container arguments cannot contain NUL." }
            return ScriptRunPlan(GeneralCommandLine(engine.first()).withParameters(argv).withWorkingDirectory(work)
                .withEnvironment(command.environment).withParentEnvironmentType(command.parentEnvironmentType)
                .withCharset(command.charset))
        }
        val owner = UUID.randomUUID().toString()
        val name = "karyoforge-$owner"
        val argv = engine.drop(1) + listOf("run", "--rm", "--pull=never", "--init", "--name", name,
            "--label", "$OWNER_LABEL=$owner", "--mount", "type=bind,source=$work,target=$ROOT", "--workdir", ROOT) +
            command.environment.keys.flatMap { listOf("--env", it) } +
            (if (options is JupyterRunOptions) listOf("--publish", "127.0.0.1:${options.port}:${options.port}") else emptyList()) +
            listOf("--entrypoint", requireNotNull(command.exePath), image) + command.parametersList.list
        require(engine.none { '\u0000' in it } && argv.none { '\u0000' in it }) { "Container arguments cannot contain NUL." }
        val wrapped = GeneralCommandLine(engine.first()).withParameters(argv).withWorkingDirectory(work)
            .withEnvironment(command.environment).withParentEnvironmentType(command.parentEnvironmentType)
            .withCharset(command.charset)
        return ScriptRunPlan(wrapped, engine.toList(), name, owner)
    }
}
