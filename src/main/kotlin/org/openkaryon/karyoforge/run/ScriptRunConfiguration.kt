package org.openkaryon.karyoforge.run

import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.options.ConfigurationException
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

abstract class ScriptRunOptions(defaultCommand: String) : RunConfigurationOptions() {
    var command by string(defaultCommand)
    var script by string()
    var arguments by string()
    var workingDirectory by string("\$PROJECT_DIR\$")
    var environment by linkedMap<String, String>()
    var inheritEnvironment by property(true)
    var environmentKind by string("LOCAL")
    var environmentPrefix by string()
    var environmentManager by string()
}

abstract class ScriptRunConfiguration(project: Project, factory: ConfigurationFactory, name: String) :
    RunConfigurationBase<ScriptRunOptions>(project, factory, name) {

    protected abstract val toolName: String
    protected abstract val editorFieldPrefix: String
    protected open val scriptLabel: String = "Script"

    public override fun getOptions(): ScriptRunOptions = super.getOptions() as ScriptRunOptions

    override fun getConfigurationEditor(): SettingsEditor<ScriptRunConfiguration> =
        ScriptRunEditor(editorFieldPrefix, scriptLabel, this is RScriptRunConfiguration)

    protected abstract fun entryArguments(script: Path?, hasExplicitArguments: Boolean, workingDirectory: Path): List<String>

    override fun checkConfiguration() {
        try {
            commandLine()
        } catch (error: IllegalArgumentException) {
            throw RuntimeConfigurationError(error.message ?: "Check the $toolName settings.")
        }
    }

    override fun getState(executor: Executor, environment: ExecutionEnvironment): CommandLineState {
        val command = try {
            commandLine()
        } catch (error: IllegalArgumentException) {
            throw ExecutionException(error.message ?: "Check the $toolName settings.", error)
        }
        return object : CommandLineState(environment) {
            override fun startProcess(): KillableProcessHandler {
                if (!TrustedProjects.isProjectTrusted(project)) {
                    throw ExecutionException("Trust this project before starting this configuration.")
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
        val argv = command.drop(1) + entryArguments(script, arguments.isNotEmpty() || command.size > 1, work) + arguments
        require('\u0000' !in executable && argv.none { '\u0000' in it }) { "Command arguments cannot contain NUL." }
        val variables = settings.environment.toMap()
        for ((name, value) in variables) {
            require(ENVIRONMENT_NAME.matches(name)) { "Invalid environment variable name: $name" }
            require('\u0000' !in value) { "Environment variable values cannot contain NUL." }
        }

        val prepared = GeneralCommandLine(executable)
            .withParameters(argv)
            .withWorkingDirectory(work)
            .withEnvironment(variables)
            .withParentEnvironmentType(if (settings.inheritEnvironment) GeneralCommandLine.ParentEnvironmentType.CONSOLE
                else GeneralCommandLine.ParentEnvironmentType.NONE)
        return ScriptRunEnvironment.apply(prepared, settings, macros, work)
    }

    private companion object {
        val ENVIRONMENT_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")
    }
}

internal open class ScriptRunEditor(fieldPrefix: String, private val scriptLabel: String, allowRenv: Boolean = false) : SettingsEditor<ScriptRunConfiguration>() {
    private val command = JBTextField().apply { name = "${fieldPrefix}Command" }
    private val script = JBTextField().apply { name = "${fieldPrefix}Script" }
    private val arguments = JBTextField().apply { name = "${fieldPrefix}Arguments" }
    private val workingDirectory = JBTextField().apply { name = "${fieldPrefix}WorkingDirectory" }
    private val environment = EnvironmentVariablesComponent()
    private val environmentKind = ComboBox(RunEnvironmentKind.entries.filter { allowRenv || it != RunEnvironmentKind.RENV }.toTypedArray()).apply { name = "runEnvironmentKind" }
    private val environmentPrefix = JBTextField().apply { name = "runEnvironmentPrefix" }
    private val environmentManager = JBTextField().apply { name = "runEnvironmentManager" }

    init {
        environmentKind.addActionListener { updateEnvironmentFields() }
        updateEnvironmentFields()
    }

    private fun updateEnvironmentFields() {
        val managed = environmentKind.selectedItem != RunEnvironmentKind.LOCAL
        environmentPrefix.isEnabled = managed
        environmentManager.isEnabled = environmentKind.selectedItem in setOf(RunEnvironmentKind.CONDA, RunEnvironmentKind.MAMBA, RunEnvironmentKind.MICROMAMBA)
    }

    override fun createEditor() = FormBuilder.createFormBuilder()
        .addLabeledComponent("Executable and options", command)
        .addLabeledComponent(scriptLabel, script)
        .addLabeledComponent("Arguments", arguments)
        .addLabeledComponent("Working directory", workingDirectory)
        .addComponent(environment)
        .addLabeledComponent("Run environment", environmentKind)
        .addLabeledComponent("Environment prefix", environmentPrefix)
        .addLabeledComponent("Manager command", environmentManager)
        .panel

    override fun resetEditorFrom(configuration: ScriptRunConfiguration) {
        val options = configuration.options
        command.text = options.command.orEmpty()
        script.text = options.script.orEmpty()
        arguments.text = options.arguments.orEmpty()
        workingDirectory.text = options.workingDirectory.orEmpty()
        environment.envs = options.environment
        environment.isPassParentEnvs = options.inheritEnvironment
        environmentKind.selectedItem = RunEnvironmentKind.entries.find { it.name == options.environmentKind }
        environmentPrefix.text = options.environmentPrefix.orEmpty()
        environmentManager.text = options.environmentManager.orEmpty()
        updateEnvironmentFields()
    }

    override fun applyEditorTo(configuration: ScriptRunConfiguration) {
        val selected = environmentKind.selectedItem as? RunEnvironmentKind
            ?: throw ConfigurationException("Select a supported run environment.")
        configuration.options.apply {
            this.environmentKind = selected.name
            this.environmentPrefix = this@ScriptRunEditor.environmentPrefix.text
            this.environmentManager = this@ScriptRunEditor.environmentManager.text
            this.command = this@ScriptRunEditor.command.text
            this.script = this@ScriptRunEditor.script.text
            this.arguments = this@ScriptRunEditor.arguments.text
            this.workingDirectory = this@ScriptRunEditor.workingDirectory.text
            this.environment = LinkedHashMap(this@ScriptRunEditor.environment.envs)
            inheritEnvironment = this@ScriptRunEditor.environment.isPassParentEnvs
        }
    }
}
