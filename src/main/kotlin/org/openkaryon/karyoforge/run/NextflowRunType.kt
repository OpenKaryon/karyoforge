package org.openkaryon.karyoforge.run

import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationTypeBase
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import java.nio.file.Path

class NextflowRunOptions : ScriptRunOptions("nextflow")

class NextflowRunConfiguration(project: Project, factory: ConfigurationFactory, name: String) :
    ScriptRunConfiguration(project, factory, name) {

    override val toolName = "Nextflow"
    override val editorFieldPrefix = "nextflowRun"
    override val scriptLabel = "Workflow script"

    public override fun getOptions(): NextflowRunOptions = super.getOptions() as NextflowRunOptions

    override fun entryArguments(script: String?, hasExplicitArguments: Boolean, workingDirectory: Path): List<String> {
        requireNotNull(script) { "Choose a Nextflow workflow script." }
        return listOf("run", script)
    }
}

class NextflowRunType : ConfigurationTypeBase(
    ID, "KaryoForge Nextflow", "Run a Nextflow workflow using the selected run target", AllIcons.RunConfigurations.Application
) {
    init {
        addFactory(object : ConfigurationFactory(this) {
            override fun isApplicable(project: Project): Boolean = org.openkaryon.karyoforge.usage.UsageUi.workflowAvailable(
                project, org.openkaryon.karyoforge.usage.UsageCatalog.Capability.NEXTFLOW_SETUP)
            override fun getId(): String = "Nextflow"

            override fun getOptionsClass(): Class<NextflowRunOptions> = NextflowRunOptions::class.java

            override fun createTemplateConfiguration(project: Project): RunConfiguration =
                NextflowRunConfiguration(project, this, "Nextflow").apply { options.script = "main.nf" }
        })
    }

    companion object {
        const val ID = "org.openkaryon.karyoforge.run.nextflow"
    }
}
