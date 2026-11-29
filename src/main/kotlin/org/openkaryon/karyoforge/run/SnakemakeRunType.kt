package org.openkaryon.karyoforge.run

import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationTypeBase
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import java.nio.file.Path

class SnakemakeRunOptions : ScriptRunOptions("snakemake")

class SnakemakeRunConfiguration(project: Project, factory: ConfigurationFactory, name: String) :
    ScriptRunConfiguration(project, factory, name) {

    override val toolName = "Snakemake"
    override val editorFieldPrefix = "snakemakeRun"
    override val scriptLabel = "Workflow script"

    public override fun getOptions(): SnakemakeRunOptions = super.getOptions() as SnakemakeRunOptions

    override fun entryArguments(script: String?, hasExplicitArguments: Boolean, workingDirectory: Path): List<String> {
        requireNotNull(script) { "Choose a Snakemake workflow script." }
        return listOf("--snakefile", script)
    }
}

class SnakemakeRunType : ConfigurationTypeBase(
    ID, "KaryoForge Snakemake", "Run a Snakemake workflow using the selected run target", AllIcons.RunConfigurations.Application
) {
    init {
        addFactory(object : ConfigurationFactory(this) {
            override fun isApplicable(project: Project): Boolean = org.openkaryon.karyoforge.usage.UsageUi.workflowAvailable(
                project, org.openkaryon.karyoforge.usage.UsageCatalog.Capability.SNAKEMAKE_SETUP)
            override fun getId(): String = "Snakemake"

            override fun getOptionsClass(): Class<SnakemakeRunOptions> = SnakemakeRunOptions::class.java

            override fun createTemplateConfiguration(project: Project): RunConfiguration =
                SnakemakeRunConfiguration(project, this, "Snakemake").apply {
                    options.script = "Snakefile"
                    options.arguments = "--cores 1"
                }
        })
    }

    companion object {
        const val ID = "org.openkaryon.karyoforge.run.snakemake"
    }
}
