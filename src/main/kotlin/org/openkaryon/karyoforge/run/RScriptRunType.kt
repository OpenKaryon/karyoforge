package org.openkaryon.karyoforge.run

import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationTypeBase
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import java.nio.file.Path

class RScriptRunOptions : ScriptRunOptions("Rscript")

class RScriptRunConfiguration(project: Project, factory: ConfigurationFactory, name: String) :
    ScriptRunConfiguration(project, factory, name) {

    override val toolName = "R script"
    override val editorFieldPrefix = "rScriptRun"
    override val scriptLabel = "R script"

    public override fun getOptions(): RScriptRunOptions = super.getOptions() as RScriptRunOptions

    override fun entryArguments(script: Path?, hasExplicitArguments: Boolean): List<String> {
        requireNotNull(script) { "Choose an R script." }
        return listOf(script.toString())
    }
}

class RScriptRunType : ConfigurationTypeBase(
    ID, "KaryoForge R script", "Run a local R script", AllIcons.RunConfigurations.Application
) {
    init {
        addFactory(object : ConfigurationFactory(this) {
            override fun getId(): String = "R script"

            override fun getOptionsClass(): Class<RScriptRunOptions> = RScriptRunOptions::class.java

            override fun createTemplateConfiguration(project: Project): RunConfiguration =
                RScriptRunConfiguration(project, this, "R script").apply { options.script = "main.R" }
        })
    }

    companion object {
        const val ID = "org.openkaryon.karyoforge.run.rscript"
    }
}
