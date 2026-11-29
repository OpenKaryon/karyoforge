package org.openkaryon.karyoforge.run

import com.google.gson.Gson
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationTypeBase
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.icons.AllIcons
import com.intellij.openapi.components.PathMacroManager
import com.intellij.openapi.project.Project
import java.nio.file.Files
import java.nio.file.Path

class RScriptRunOptions : ScriptRunOptions("Rscript")

class RScriptRunConfiguration(project: Project, factory: ConfigurationFactory, name: String) :
    ScriptRunConfiguration(project, factory, name) {

    override val toolName = "R script"
    override val editorFieldPrefix = "rScriptRun"
    override val scriptLabel = "R script"

    public override fun getOptions(): RScriptRunOptions = super.getOptions() as RScriptRunOptions

    override fun entryArguments(script: String?, hasExplicitArguments: Boolean, workingDirectory: Path): List<String> =
        entryArguments(script, hasExplicitArguments, workingDirectory, ScriptRunTarget.ROOT)

    override fun entryArguments(
        script: String?, hasExplicitArguments: Boolean, workingDirectory: Path, targetRoot: String
    ): List<String> {
        requireNotNull(script) { "Choose an R script." }
        if (options.environmentKind != RunEnvironmentKind.RENV.name) return listOf(script)

        val selected = PathMacroManager.getInstance(project).expandPath(options.environmentPrefix.orEmpty().trim())
        require(selected.isNotBlank()) { "Choose an existing renv project." }
        val directory = if (ScriptRunTarget.kind(options) == RunTargetKind.LOCAL) {
            workingDirectory.resolve(selected).normalize().also {
                require(Files.isRegularFile(it.resolve("renv.lock"))) { "Selected renv project has no renv.lock: $it" }
            }.toString()
        } else ScriptRunTarget.targetPath(selected, workingDirectory, targetRoot)
        val json = Gson()
        val expression = "renv::load(project=" + json.toJson(directory.toString()) +
            ");source(" + json.toJson(script) + ",chdir=FALSE)"
        return listOf("--vanilla", "-e", expression)
    }
}

class RScriptRunType : ConfigurationTypeBase(
    ID, "KaryoForge R script", "Run an R script using the selected run target", AllIcons.RunConfigurations.Application
) {
    init {
        addFactory(object : ConfigurationFactory(this) {
            override fun isApplicable(project: Project): Boolean = org.openkaryon.karyoforge.usage.UsageUi.workflowAvailable(
                project, org.openkaryon.karyoforge.usage.UsageCatalog.Capability.R_SETUP)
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
