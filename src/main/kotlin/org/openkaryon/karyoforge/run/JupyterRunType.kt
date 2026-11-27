package org.openkaryon.karyoforge.run

import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationTypeBase
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.icons.AllIcons
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import java.nio.file.Path

class JupyterRunOptions : ScriptRunOptions("jupyter") {
    var port by property(8888)
}

class JupyterRunConfiguration(project: Project, factory: ConfigurationFactory, name: String) :
    ScriptRunConfiguration(project, factory, name) {

    override val toolName = "Jupyter"
    override val editorFieldPrefix = "jupyterRun"

    public override fun getOptions(): JupyterRunOptions = super.getOptions() as JupyterRunOptions

    override fun getConfigurationEditor(): SettingsEditor<ScriptRunConfiguration> = JupyterRunEditor()

    override fun entryArguments(script: String?, hasExplicitArguments: Boolean, workingDirectory: Path): List<String> {
        require(options.port in 1..65535) { "Jupyter port must be between 1 and 65535." }
        val address = if (ScriptRunTarget.kind(options) == RunTargetKind.LOCAL) "127.0.0.1" else "0.0.0.0"
        return listOf(
            "lab", "--no-browser", "--ServerApp.ip=$address",
            "--ServerApp.port=${options.port}", "--ServerApp.port_retries=0", "--ServerApp.root_dir=."
        ) + listOfNotNull(script)
    }
}

class JupyterRunType : ConfigurationTypeBase(
    ID, "KaryoForge Jupyter", "Start JupyterLab locally or in a container", AllIcons.RunConfigurations.Application
) {
    init {
        addFactory(object : ConfigurationFactory(this) {
            override fun getId(): String = "Jupyter"

            override fun getOptionsClass(): Class<JupyterRunOptions> = JupyterRunOptions::class.java

            override fun createTemplateConfiguration(project: Project): RunConfiguration =
                JupyterRunConfiguration(project, this, "Jupyter")
        })
    }

    companion object {
        const val ID = "org.openkaryon.karyoforge.run.jupyter"
    }
}

private class JupyterRunEditor : ScriptRunEditor("jupyterRun", "Notebook (optional)") {
    private val port = JBTextField().apply { name = "jupyterRunPort" }

    override fun createEditor() = FormBuilder.createFormBuilder()
        .addComponent(super.createEditor())
        .addLabeledComponent("Port", port)
        .panel

    override fun resetEditorFrom(configuration: ScriptRunConfiguration) {
        super.resetEditorFrom(configuration)
        port.text = (configuration as JupyterRunConfiguration).options.port.toString()
    }

    override fun applyEditorTo(configuration: ScriptRunConfiguration) {
        val selected = port.text.trim().toIntOrNull()
        if (selected == null || selected !in 1..65535) {
            throw ConfigurationException("Jupyter port must be between 1 and 65535.")
        }
        super.applyEditorTo(configuration)
        (configuration as JupyterRunConfiguration).options.port = selected
    }
}
