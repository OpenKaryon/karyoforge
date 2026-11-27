package org.openkaryon.karyoforge.run

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.components.PathMacroManager
import com.intellij.openapi.util.SystemInfo
import com.intellij.util.EnvironmentUtil
import com.intellij.util.execution.ParametersListUtil
import java.nio.file.Files
import java.nio.file.Path

internal enum class RunEnvironmentKind(private val label: String) {
    LOCAL("Local"), VENV("Python venv"), CONDA("Conda"), MAMBA("Mamba"), MICROMAMBA("Micromamba"), RENV("R renv project");

    fun isCondaFamily(): Boolean = this in setOf(CONDA, MAMBA, MICROMAMBA)

    override fun toString(): String = label
}

internal object ScriptRunEnvironment {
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
        if (kind == RunEnvironmentKind.VENV) return applyVenv(command, options, prefix)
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

    fun applyInContainer(
        command: GeneralCommandLine, options: ScriptRunOptions, macros: PathMacroManager, work: Path
    ): GeneralCommandLine = applyOnTarget(command, options, macros, work, ScriptRunTarget.ROOT)

    fun applyOnTarget(
        command: GeneralCommandLine, options: ScriptRunOptions, macros: PathMacroManager, work: Path, targetRoot: String
    ): GeneralCommandLine {
        val kind = requireNotNull(RunEnvironmentKind.entries.find { it.name == options.environmentKind }) {
            "Select a supported run environment."
        }
        if (kind == RunEnvironmentKind.LOCAL) return command
        if (kind == RunEnvironmentKind.RENV) {
            require(options is RScriptRunOptions) { "A renv project is supported for R script configurations." }
            return command
        }
        val selected = macros.expandPath(options.environmentPrefix.orEmpty().trim())
        require(selected.isNotBlank()) { "Choose an existing environment prefix on the selected target." }
        val prefix = ScriptRunTarget.targetPath(selected, work, targetRoot)
        var argv = listOf(requireNotNull(command.exePath)) + command.parametersList.list
        if (kind.isCondaFamily()) {
            val manager = ParametersListUtil.parse(macros.expandPath(options.environmentManager.orEmpty()), false, false, true)
            require(manager.isNotEmpty() && manager.first().isNotBlank()) { "Enter the environment manager command on the selected target." }
            argv = manager + listOf("run") + (if (kind == RunEnvironmentKind.CONDA) listOf("--no-capture-output") else emptyList()) +
                listOf("--prefix", prefix) + argv
        } else {
            if (PYTHON_NAME.matches(argv.first().substringAfterLast('/'))) argv = listOf("$prefix/bin/python") + argv.drop(1)
            argv = listOf("/bin/sh", "-c",
                "export VIRTUAL_ENV=\"$1\"; export PATH=\"$1/bin:\$PATH\"; shift; exec \"$@\"",
                "karyoforge-venv", prefix) + argv
        }
        command.exePath = argv.first()
        command.parametersList.clearAll()
        command.addParameters(argv.drop(1))
        return command
    }

    private fun applyVenv(command: GeneralCommandLine, options: ScriptRunOptions, prefix: Path): GeneralCommandLine {
        require(Files.isRegularFile(prefix.resolve("pyvenv.cfg"))) { "Selected environment has no pyvenv.cfg: $prefix" }
        val scripts = prefix.resolve("Scripts")
        val bin = if (Files.isDirectory(scripts)) scripts else prefix.resolve("bin")
        require(Files.isDirectory(bin)) { "Selected venv has no Scripts or bin directory: $prefix" }

        val variables = command.environment
        val pathKey = variables.keys.firstOrNull { it.equals("PATH", ignoreCase = SystemInfo.isWindows) } ?: "PATH"
        val inherited = if (options.inheritEnvironment) {
            EnvironmentUtil.getEnvironmentMap().entries.firstOrNull { it.key.equals("PATH", ignoreCase = SystemInfo.isWindows) }?.value.orEmpty()
        } else ""
        val previous = variables[pathKey] ?: inherited
        variables[pathKey] = bin.toString() + java.io.File.pathSeparator + previous
        variables["VIRTUAL_ENV"] = prefix.toString()

        val program = requireNotNull(command.exePath)
        val name = Path.of(program).fileName.toString()
        if (PYTHON_NAME.matches(name)) {
            val interpreter = listOf(bin.resolve("python.exe"), bin.resolve("python")).firstOrNull { Files.isRegularFile(it) }
            requireNotNull(interpreter) { "Selected venv has no Python interpreter: $prefix" }
            command.exePath = interpreter.toString()
        } else if (!Path.of(program).isAbsolute) {
            val executable = listOf(bin.resolve(program), bin.resolve("$program.exe")).firstOrNull { Files.isRegularFile(it) }
            require(executable != null || (options !is JupyterRunOptions && options !is SnakemakeRunOptions)) {
                "Selected venv does not contain $program; install it explicitly or use the venv's Python module command."
            }
            if (executable != null) command.exePath = executable.toString()
        }
        return command
    }

    private val PYTHON_NAME = Regex("python(?:[0-9]+(?:\\.[0-9]+)*)?(?:\\.exe)?", RegexOption.IGNORE_CASE)
}
