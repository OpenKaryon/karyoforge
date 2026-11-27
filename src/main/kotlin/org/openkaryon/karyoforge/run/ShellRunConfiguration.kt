package org.openkaryon.karyoforge.run

import com.intellij.execution.ExecutionException
import com.intellij.execution.Executor
import com.intellij.execution.configuration.EnvironmentVariablesComponent
import com.intellij.execution.configurations.CommandLineState
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.RunConfigurationBase
import com.intellij.execution.configurations.RunConfigurationOptions
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.process.KillableProcessHandler
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.components.PathMacroManager
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import com.intellij.ui.components.JBTextField
import com.intellij.util.execution.ParametersListUtil
import com.intellij.util.ui.FormBuilder
import java.nio.file.Files
import java.nio.file.Path

class ShellRunOptions : RunConfigurationOptions() {
    var command by string("bash")
    var script by string()
    var arguments by string()
    var workingDirectory by string("\$PROJECT_DIR\$")
    var environment by linkedMap<String, String>()
    var inheritEnvironment by property(true)
}

class ShellRunConfiguration(project: Project, factory: ConfigurationFactory, name: String) :
    RunConfigurationBase<ShellRunOptions>(project, factory, name) {

    public override fun getOptions(): ShellRunOptions = super.getOptions() as ShellRunOptions

    override fun getConfigurationEditor(): SettingsEditor<ShellRunConfiguration> = ShellRunEditor()

    override fun checkConfiguration() {
        try {
            commandLine()
        } catch (error: IllegalArgumentException) {
            throw RuntimeConfigurationError(error.message ?: "Check the Shell pipeline settings.")
        }
    }

    override fun getState(executor: Executor, environment: ExecutionEnvironment): CommandLineState {
        val command = try {
            commandLine()
        } catch (error: IllegalArgumentException) {
            throw ExecutionException(error.message ?: "Check the Shell pipeline settings.", error)
        }
        return object : CommandLineState(environment) {
            override fun startProcess(): KillableProcessHandler {
                if (!TrustedProjects.isProjectTrusted(project)) {
                    throw ExecutionException("Trust this project before running a Shell pipeline.")
                }
                return KillableProcessHandler(command).apply {
                    setShouldDestroyProcessRecursively(true)
                    // Use the native tree kill when console signaling can leave child processes alive.
                    if (SystemInfo.isWindows) setShouldKillProcessSoftly(false)
                }
            }
        }
    }

    private fun commandLine(): GeneralCommandLine {
        val settings = options
        val macros = PathMacroManager.getInstance(project)
        val directory = macros.expandPath(settings.workingDirectory.orEmpty().trim())
        require(directory.isNotBlank() && !directory.contains("\$PROJECT_DIR\$")) { "Choose a working directory." }
        val specifiedDirectory = Path.of(directory)
        val work = if (specifiedDirectory.isAbsolute) {
            specifiedDirectory.normalize()
        } else {
            val base = requireNotNull(project.basePath) { "Choose an absolute working directory." }
            Path.of(base).resolve(specifiedDirectory).normalize()
        }
        require(Files.isDirectory(work)) { "Working directory does not exist: $work" }

        val command = ParametersListUtil.parse(macros.expandPath(settings.command.orEmpty()), false, false, true)
        require(command.isNotEmpty() && command.first().isNotBlank()) { "Enter an executable command." }
        val arguments = ParametersListUtil.parse(macros.expandPath(settings.arguments.orEmpty()), false, false, true)
        val entry = macros.expandPath(settings.script.orEmpty().trim())
        require(entry.isNotBlank() || arguments.isNotEmpty() || command.size > 1) {
            "Choose a script or enter explicit command arguments."
        }
        val script = entry.takeIf(String::isNotBlank)?.let {
            work.resolve(it).normalize().also { file ->
                require(Files.isRegularFile(file)) { "Script file does not exist: $file" }
            }
        }
        val program = command.first()
        val executable = if ('/' in program || (SystemInfo.isWindows && '\\' in program)) {
            work.resolve(program).normalize().also { file ->
                require(Files.isRegularFile(file)) { "Executable does not exist: $file" }
            }.toString()
        } else {
            program
        }
        val argv = command.drop(1) + listOfNotNull(script?.toString()) + arguments
        require('\u0000' !in executable && argv.none { '\u0000' in it }) { "Command arguments cannot contain NUL." }
        val variables = settings.environment.toMap()
        for ((name, value) in variables) {
            require(ENVIRONMENT_NAME.matches(name)) { "Invalid environment variable name: $name" }
            require('\u0000' !in value) { "Environment variable values cannot contain NUL." }
        }

        return GeneralCommandLine(executable)
            .withParameters(argv)
            .withWorkingDirectory(work)
            .withEnvironment(variables)
            .withParentEnvironmentType(if (settings.inheritEnvironment) GeneralCommandLine.ParentEnvironmentType.CONSOLE
                else GeneralCommandLine.ParentEnvironmentType.NONE)
    }

    private companion object {
        val ENVIRONMENT_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")
    }
}

private class ShellRunEditor : SettingsEditor<ShellRunConfiguration>() {
    private val command = JBTextField().apply { name = "shellPipelineCommand" }
    private val script = JBTextField().apply { name = "shellPipelineScript" }
    private val arguments = JBTextField().apply { name = "shellPipelineArguments" }
    private val workingDirectory = JBTextField().apply { name = "shellPipelineWorkingDirectory" }
    private val environment = EnvironmentVariablesComponent()

    override fun createEditor() = FormBuilder.createFormBuilder()
        .addLabeledComponent("Executable and options", command)
        .addLabeledComponent("Script", script)
        .addLabeledComponent("Arguments", arguments)
        .addLabeledComponent("Working directory", workingDirectory)
        .addComponent(environment)
        .panel

    override fun resetEditorFrom(configuration: ShellRunConfiguration) {
        val options = configuration.options
        command.text = options.command.orEmpty()
        script.text = options.script.orEmpty()
        arguments.text = options.arguments.orEmpty()
        workingDirectory.text = options.workingDirectory.orEmpty()
        environment.envs = options.environment
        environment.isPassParentEnvs = options.inheritEnvironment
    }

    override fun applyEditorTo(configuration: ShellRunConfiguration) {
        configuration.options.apply {
            this.command = this@ShellRunEditor.command.text
            this.script = this@ShellRunEditor.script.text
            this.arguments = this@ShellRunEditor.arguments.text
            this.workingDirectory = this@ShellRunEditor.workingDirectory.text
            this.environment = LinkedHashMap(this@ShellRunEditor.environment.envs)
            inheritEnvironment = this@ShellRunEditor.environment.isPassParentEnvs
        }
    }
}
