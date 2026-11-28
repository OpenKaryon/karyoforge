package org.openkaryon.karyoforge.run

import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.components.JBLabel
import javax.swing.JButton
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import com.intellij.openapi.options.ConfigurationException
import com.intellij.execution.ExecutionException
import com.intellij.execution.Executor
import com.intellij.execution.configurations.CommandLineState
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.RunConfigurationBase
import com.intellij.execution.configurations.RunConfigurationOptions
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.process.KillableProcessHandler
import com.intellij.execution.process.ProcessHandler
import com.intellij.openapi.options.ShowSettingsUtil
import org.openkaryon.karyoforge.remote.ManagedSshProcessHandler
import org.openkaryon.karyoforge.remote.SlurmProcessHandler
import org.openkaryon.karyoforge.remote.RemoteHostProfile
import org.openkaryon.karyoforge.remote.RemoteHosts
import org.openkaryon.karyoforge.remote.RemoteHostsConfigurable
import org.openkaryon.karyoforge.remote.RemoteShellArguments
import java.util.UUID
import javax.swing.DefaultComboBoxModel
import javax.swing.DefaultListCellRenderer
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
    var runTarget by string("LOCAL")
    var containerRuntime by string("docker")
    var containerImage by string()
    var linuxWorkingDirectory by string()
    var remoteProfileId by string()
    var remoteWorkingDirectory by string()
    var slurmName by string("KaryoForge")
    var slurmPartition by string()
    var slurmTime by string("00:30:00")
    var slurmCpus by property(1)
    var slurmMemory by string()
    var slurmLogs by string()
}

abstract class ScriptRunConfiguration(project: Project, factory: ConfigurationFactory, name: String) :
    RunConfigurationBase<ScriptRunOptions>(project, factory, name) {

    protected abstract val toolName: String
    protected abstract val editorFieldPrefix: String
    protected open val scriptLabel: String = "Script"

    public override fun getOptions(): ScriptRunOptions = super.getOptions() as ScriptRunOptions

    override fun getConfigurationEditor(): SettingsEditor<ScriptRunConfiguration> =
        ScriptRunEditor(editorFieldPrefix, scriptLabel, this is RScriptRunConfiguration)

    protected abstract fun entryArguments(script: String?, hasExplicitArguments: Boolean, workingDirectory: Path): List<String>

    protected open fun entryArguments(
        script: String?, hasExplicitArguments: Boolean, workingDirectory: Path, targetRoot: String
    ): List<String> = entryArguments(script, hasExplicitArguments, workingDirectory)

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
            override fun startProcess(): ProcessHandler {
                if (!TrustedProjects.isProjectTrusted(project)) {
                    throw ExecutionException("Trust this project before starting this configuration.")
                }
                command.ssh?.let { return ManagedSshProcessHandler.create(project, it) }
                command.slurm?.let { return SlurmProcessHandler.create(project, it) }
                if (command.containerName.isNotEmpty()) return OwnedContainerProcessHandler(command)
                return KillableProcessHandler(command.command).apply {
                    setShouldDestroyProcessRecursively(true)
                    // Use the native tree kill when console signaling can leave child processes alive.
                    if (SystemInfo.isWindows) setShouldKillProcessSoftly(false)
                }
            }
        }
    }

    private fun commandLine(): ScriptRunPlan {
        val settings = options
        val target = ScriptRunTarget.kind(settings)
        val local = target == RunTargetKind.LOCAL
        val macros = PathMacroManager.getInstance(project)
        val remote = if (target == RunTargetKind.SSH || target == RunTargetKind.SLURM) SshRunTarget.context(settings, macros) else null
        val targetRoot = remote?.directory ?: ScriptRunTarget.ROOT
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
            if (local) work.resolve(it).normalize().also { file ->
                require(Files.isRegularFile(file)) { "Script file does not exist: $file" }
            }.toString() else ScriptRunTarget.targetPath(it, work, targetRoot)
        }
        val program = command.first()
        val executable = if (local && ('/' in program || (SystemInfo.isWindows && '\\' in program))) {
            work.resolve(program).normalize().also { file ->
                require(Files.isRegularFile(file)) { "Executable does not exist: $file" }
            }.toString()
        } else {
            program
        }
        val argv = command.drop(1) + entryArguments(script, arguments.isNotEmpty() || command.size > 1, work, targetRoot) + arguments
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
        val activated = if (local) ScriptRunEnvironment.apply(prepared, settings, macros, work)
            else ScriptRunEnvironment.applyOnTarget(prepared, settings, macros, work, targetRoot)
        return if (remote != null) {
            if (target == RunTargetKind.SLURM) SlurmRunTarget.wrap(activated, settings, work, remote)
            else SshRunTarget.wrap(activated, settings, work, remote)
        } else ScriptRunTarget.wrap(activated, settings, macros, work)
    }

    private companion object {
        val ENVIRONMENT_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")
    }
}

internal open class ScriptRunEditor(fieldPrefix: String, private val scriptLabel: String, private val allowRenv: Boolean = false) : SettingsEditor<ScriptRunConfiguration>() {
    private val command = JBTextField().apply { name = "${fieldPrefix}Command" }
    private val script = JBTextField().apply { name = "${fieldPrefix}Script" }
    private val arguments = JBTextField().apply { name = "${fieldPrefix}Arguments" }
    private val workingDirectory = JBTextField().apply { name = "${fieldPrefix}WorkingDirectory" }
    private val environment = EnvironmentVariablesEditor()
    private val environmentKind = ComboBox(RunEnvironmentKind.entries.filter { allowRenv || it != RunEnvironmentKind.RENV }.toTypedArray()).apply { name = "runEnvironmentKind" }
    private val environmentPrefix = JBTextField().apply { name = "runEnvironmentPrefix" }
    private val environmentManager = JBTextField().apply { name = "runEnvironmentManager" }
    private val targetKind = ComboBox(RunTargetKind.entries.toTypedArray()).apply { name = "scriptRunTarget" }
    private val runtimeCommand = JBTextField().apply { name = "scriptContainerRuntime" }
    private val image = JBTextField().apply { name = "scriptContainerImage" }
    private val linuxDirectory = JBTextField().apply { name = "scriptLinuxWorkingDirectory" }
    private val linuxPanel = FormBuilder.createFormBuilder()
        .addLabeledComponent("Linux working directory (WSL bridge)", linuxDirectory)
        .addComponent(JBLabel("Leave empty on native Linux; use an explicit Linux mapping for a bridge."))
        .panel
    private val containerPanel = FormBuilder.createFormBuilder()
        .addLabeledComponent("Container runtime command", runtimeCommand)
        .addLabeledComponent("Existing image or local SIF", image)
        .addComponent(linuxPanel)
        .addComponent(JBLabel("Tools and environments must already exist in the selected image."))
        .panel
    private val sshProfile = ComboBox<RemoteHostProfile>().apply {
        name = "scriptSshProfile"
        renderer = DefaultListCellRenderer().apply { putClientProperty("html.disable", true) }
    }
    private val remoteDirectory = JBTextField().apply { name = "scriptSshWorkingDirectory" }
    private val editHosts = JButton("Edit SSH hosts").apply { name = "editRunSshHosts" }
    private val remotePanel = FormBuilder.createFormBuilder()
        .addLabeledComponent("Saved SSH host", sshProfile)
        .addComponent(editHosts)
        .addLabeledComponent("Remote working directory (profile default if empty)", remoteDirectory)
        .addComponent(JBLabel("Files and dependencies must already exist on the selected host."))
        .addComponent(JBLabel("Environment inheritance uses the remote host."))
        .panel
    private val slurmName = JBTextField().apply { name = "slurmJobName" }
    private val slurmPartition = JBTextField().apply { name = "slurmPartition" }
    private val slurmTime = JBTextField().apply { name = "slurmTime" }
    private val slurmCpus = JBTextField().apply { name = "slurmCpus" }
    private val slurmMemory = JBTextField().apply { name = "slurmMemory" }
    private val slurmLogs = JBTextField().apply { name = "slurmLogs" }
    private val slurmPanel = FormBuilder.createFormBuilder()
        .addLabeledComponent("Slurm job name", slurmName)
        .addLabeledComponent("Partition (cluster default if empty)", slurmPartition)
        .addLabeledComponent("Time limit", slurmTime)
        .addLabeledComponent("CPUs per task", slurmCpus)
        .addLabeledComponent("Memory (optional)", slurmMemory)
        .addLabeledComponent("Remote log directory (optional)", slurmLogs)
        .panel
    private val discover = JButton("Find existing environments").apply { name = "findRunEnvironments" }
    private val discoveryStatus = JBLabel().apply { name = "runEnvironmentDiscoveryStatus" }
    private var owner: Project? = null
    private var discoveryBusy = false
    private var discoveryPopup: JBPopup? = null
    private val discoveryIndicators = ConcurrentHashMap.newKeySet<ProgressIndicator>()
    @Volatile private var disposed = false
    @Volatile private var generation = 0

    init {
        editHosts.addActionListener {
            val selected = (sshProfile.selectedItem as? RemoteHostProfile)?.id()
            ShowSettingsUtil.getInstance().editConfigurable(sshProfile, RemoteHostsConfigurable())
            reloadSshProfiles(selected)
        }
        discover.addActionListener { discoverEnvironments() }
        targetKind.addActionListener {
            ++generation
            discoveryIndicators.forEach { it.cancel() }
            discoveryPopup?.cancel()
            discoveryBusy = false
            discoveryStatus.text = ""
            updateEnvironmentFields()
        }
        environmentKind.addActionListener { updateEnvironmentFields() }
        updateEnvironmentFields()
    }

    private fun reloadSshProfiles(selected: UUID?) {
        val profiles = RemoteHosts.getInstance().profiles()
        sshProfile.model = DefaultComboBoxModel(profiles.toTypedArray())
        sshProfile.selectedItem = profiles.find { it.id() == selected }
    }

    private fun updateEnvironmentFields() {
        val managed = environmentKind.selectedItem != RunEnvironmentKind.LOCAL
        environmentPrefix.isEnabled = managed
        val selected = environmentKind.selectedItem as? RunEnvironmentKind
        environmentManager.isEnabled = selected?.isCondaFamily() == true
        if (environmentManager.isEnabled && (environmentManager.text.isBlank() ||
                environmentManager.text in setOf("conda", "mamba", "micromamba"))) {
            environmentManager.text = selected!!.name.lowercase(Locale.ROOT)
        }
        val target = targetKind.selectedItem as? RunTargetKind
        containerPanel.isVisible = target?.isContainer() == true
        linuxPanel.isVisible = target?.isSif() == true
        remotePanel.isVisible = target == RunTargetKind.SSH || target == RunTargetKind.SLURM
        slurmPanel.isVisible = target == RunTargetKind.SLURM
        if (target?.isContainer() == true &&
            (runtimeCommand.text.isBlank() || runtimeCommand.text in setOf("docker", "podman", "apptainer", "singularity"))) {
            runtimeCommand.text = target.name.lowercase(Locale.ROOT)
        }
        discover.isEnabled = owner != null && !discoveryBusy && target == RunTargetKind.LOCAL
    }

    private fun discoverEnvironments() {
        val project = owner?.takeUnless { it.isDisposed } ?: return
        if (targetKind.selectedItem != RunTargetKind.LOCAL) return
        if (!TrustedProjects.isProjectTrusted(project)) {
            discoveryStatus.text = "Trust this project before discovering environments."
            return
        }
        val macros = PathMacroManager.getInstance(project)
        val directory = try {
            val text = macros.expandPath(workingDirectory.text.trim())
            require(text.isNotBlank() && !text.contains("\$PROJECT_DIR\$"))
            val path = Path.of(text)
            if (path.isAbsolute) path.normalize() else Path.of(requireNotNull(project.basePath)).resolve(path).normalize()
        } catch (_: IllegalArgumentException) {
            discoveryStatus.text = "Choose a valid working directory first."
            return
        }
        val selected = environmentKind.selectedItem as? RunEnvironmentKind ?: return
        val manager = macros.expandPath(environmentManager.text.trim())
        val variables = environment.envs.toMap()
        val inherit = environment.isPassParentEnvs
        val request = ++generation
        discoveryPopup?.cancel()
        discoveryBusy = true
        updateEnvironmentFields()
        discoveryStatus.text = "Reading existing environments…"
        object : Task.Backgroundable(project, discover, "Find KaryoForge environments", true,
            null) {
            private lateinit var inventory: EnvironmentInventory

            override fun run(indicator: ProgressIndicator) {
                discoveryIndicators.add(indicator)
                try {
                    if (disposed || generation != request) indicator.cancel()
                    indicator.checkCanceled()
                    inventory = RunEnvironmentDiscovery.discover(directory, selected, manager, variables, inherit)
                    indicator.checkCanceled()
                } finally {
                    discoveryIndicators.remove(indicator)
                }
            }

            override fun onSuccess() {
                if (disposed || project.isDisposed || generation != request) return
                val candidates = inventory.candidates.filter { allowRenv || it.kind != RunEnvironmentKind.RENV }
                discoveryStatus.toolTipText = inventory.problems.joinToString("; ").ifBlank { null }
                discoveryStatus.text = when {
                    inventory.problems.isNotEmpty() -> inventory.problems.first()
                    candidates.isEmpty() -> "No existing environments found; enter a path manually."
                    else -> "Choose a result to select it."
                }
                if (candidates.isNotEmpty() && discover.isShowing) {
                    discoveryPopup = JBPopupFactory.getInstance().createPopupChooserBuilder(candidates)
                        .setTitle("Select an existing environment")
                        .setAccessibleName("Existing run environments")
                        .setRequestFocus(true)
                        .setModalContext(true)
                        .setItemChosenCallback { candidate ->
                            if (!disposed && !project.isDisposed && generation == request) {
                                environmentKind.selectedItem = candidate.kind
                                environmentPrefix.text = candidate.path.toString()
                                if (candidate.manager.isNotBlank()) environmentManager.text = candidate.manager
                                discoveryStatus.text = "Selected ${candidate.kind}: ${candidate.path}"
                            }
                        }.createPopup().also { it.showUnderneathOf(discover) }
                }
            }

            override fun onCancel() {
                if (!disposed && generation == request) discoveryStatus.text = "Discovery cancelled."
            }

            override fun onThrowable(error: Throwable) {
                if (!disposed && generation == request) discoveryStatus.text = "Discovery failed: ${error.message}"
            }

            override fun onFinished() {
                if (!disposed && generation == request) {
                    discoveryBusy = false
                    updateEnvironmentFields()
                }
            }
        }.queue()
    }

    override fun disposeEditor() {
        disposed = true
        ++generation
        discoveryIndicators.forEach { it.cancel() }
        discoveryPopup?.cancel()
    }

    override fun createEditor() = FormBuilder.createFormBuilder()
        .addLabeledComponent("Executable and options", command)
        .addLabeledComponent(scriptLabel, script)
        .addLabeledComponent("Arguments", arguments)
        .addLabeledComponent("Working directory", workingDirectory)
        .addComponent(environment)
        .addLabeledComponent("Run target", targetKind)
        .addComponent(containerPanel)
        .addComponent(remotePanel)
        .addComponent(slurmPanel)
        .addLabeledComponent("Run environment", environmentKind)
        .addLabeledComponent("Environment prefix", environmentPrefix)
        .addLabeledComponent("Manager command", environmentManager)
        .addComponent(discover)
        .addComponent(discoveryStatus)
        .panel

    override fun resetEditorFrom(configuration: ScriptRunConfiguration) {
        ++generation
        discoveryIndicators.forEach { it.cancel() }
        discoveryPopup?.cancel()
        discoveryBusy = false
        owner = configuration.project
        discoveryStatus.text = ""
        discoveryStatus.toolTipText = null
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
        targetKind.selectedItem = RunTargetKind.entries.find { it.name == options.runTarget }
        runtimeCommand.text = options.containerRuntime.orEmpty()
        image.text = options.containerImage.orEmpty()
        linuxDirectory.text = options.linuxWorkingDirectory.orEmpty()
        remoteDirectory.text = options.remoteWorkingDirectory.orEmpty()
        slurmName.text = options.slurmName.orEmpty()
        slurmPartition.text = options.slurmPartition.orEmpty()
        slurmTime.text = options.slurmTime.orEmpty()
        slurmCpus.text = options.slurmCpus.toString()
        slurmMemory.text = options.slurmMemory.orEmpty()
        slurmLogs.text = options.slurmLogs.orEmpty()
        reloadSshProfiles(runCatching { UUID.fromString(options.remoteProfileId.orEmpty()) }.getOrNull())
        updateEnvironmentFields()
    }

    override fun applyEditorTo(configuration: ScriptRunConfiguration) {
        val selected = environmentKind.selectedItem as? RunEnvironmentKind
            ?: throw ConfigurationException("Select a supported run environment.")
        val target = targetKind.selectedItem as? RunTargetKind
            ?: throw ConfigurationException("Select a supported run target.")
        val host = sshProfile.selectedItem as? RemoteHostProfile
        if (target == RunTargetKind.SSH || target == RunTargetKind.SLURM) {
            if (host == null) throw ConfigurationException("Select a saved SSH host.")
            try {
                RemoteShellArguments.directory(remoteDirectory.text.trim().ifBlank { host.workingDirectory() })
            } catch (failure: IllegalArgumentException) { throw ConfigurationException(failure.message.orEmpty()) }
        }
        val cpus = slurmCpus.text.toIntOrNull() ?: 0
        if (target == RunTargetKind.SLURM) {
            try {
                org.openkaryon.karyoforge.remote.SlurmOptions(slurmName.text, slurmPartition.text, slurmTime.text,
                    cpus, slurmMemory.text, slurmLogs.text)
            } catch (failure: IllegalArgumentException) { throw ConfigurationException(failure.message.orEmpty()) }
        }
        configuration.options.apply {
            runTarget = target.name
            if (host != null) remoteProfileId = host.id().toString()
            remoteWorkingDirectory = remoteDirectory.text
            this.slurmName = this@ScriptRunEditor.slurmName.text
            this.slurmPartition = this@ScriptRunEditor.slurmPartition.text
            this.slurmTime = this@ScriptRunEditor.slurmTime.text
            slurmCpus = if (cpus > 0) cpus else 1
            this.slurmMemory = this@ScriptRunEditor.slurmMemory.text
            this.slurmLogs = this@ScriptRunEditor.slurmLogs.text
            containerRuntime = runtimeCommand.text
            containerImage = image.text
            linuxWorkingDirectory = linuxDirectory.text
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
