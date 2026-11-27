package org.openkaryon.karyoforge.run

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.components.PathMacroManager
import com.intellij.openapi.util.SystemInfo
import com.intellij.util.execution.ParametersListUtil
import java.nio.file.Files
import java.nio.file.Path

internal enum class RunEnvironmentKind(private val label: String) {
    LOCAL("Local"), CONDA("Conda"), MAMBA("Mamba"), MICROMAMBA("Micromamba"), RENV("R renv project");

    override fun toString(): String = label
}

internal object CondaRunEnvironment {
    fun apply(
        command: GeneralCommandLine,
        options: ScriptRunOptions,
        macros: PathMacroManager,
        workingDirectory: Path
    ): GeneralCommandLine {
        val kind = RunEnvironmentKind.entries.find { it.name == options.environmentKind }
        requireNotNull(kind) { "Select a supported run environment." }
        if (kind == RunEnvironmentKind.LOCAL) return command
        if (kind == RunEnvironmentKind.RENV) {
            require(options is RScriptRunOptions) { "A renv project is supported for R script configurations." }
            return command
        }

        val prefixText = macros.expandPath(options.environmentPrefix.orEmpty().trim())
        require(prefixText.isNotBlank()) { "Choose an existing environment prefix." }
        val prefix = workingDirectory.resolve(prefixText).normalize()
        require(Files.isDirectory(prefix.resolve("conda-meta"))) {
            "Selected prefix is not an installed Conda environment: $prefix"
        }
        val manager = ParametersListUtil.parse(macros.expandPath(options.environmentManager.orEmpty()), false, false, true)
        require(manager.isNotEmpty() && manager.first().isNotBlank()) { "Enter the environment manager command." }
        val executable = manager.first()
        val program = if ('/' in executable || (SystemInfo.isWindows && '\\' in executable)) {
            workingDirectory.resolve(executable).normalize().also {
                require(Files.isRegularFile(it)) { "Environment manager does not exist: $it" }
            }.toString()
        } else executable

        val original = listOf(requireNotNull(command.exePath)) + command.parametersList.list
        val wrapper = manager.drop(1) + listOf("run") +
            (if (kind == RunEnvironmentKind.CONDA) listOf("--no-capture-output") else emptyList()) +
            listOf("--prefix", prefix.toString()) + original
        require('\u0000' !in program && wrapper.none { '\u0000' in it }) {
            "Environment manager arguments cannot contain NUL."
        }
        command.exePath = program
        command.parametersList.clearAll()
        command.addParameters(wrapper)
        return command
    }
}
