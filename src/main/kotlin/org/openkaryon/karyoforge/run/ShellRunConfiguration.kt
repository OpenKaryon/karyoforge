package org.openkaryon.karyoforge.run

import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.openapi.project.Project
import java.nio.file.Path

class ShellRunOptions : ScriptRunOptions("bash")

class ShellRunConfiguration(project: Project, factory: ConfigurationFactory, name: String) :
    ScriptRunConfiguration(project, factory, name) {

    override val toolName = "Shell pipeline"
    override val editorFieldPrefix = "shellPipeline"

    public override fun getOptions(): ShellRunOptions = super.getOptions() as ShellRunOptions

    override fun entryArguments(script: Path?, hasExplicitArguments: Boolean, workingDirectory: Path): List<String> {
        require(script != null || hasExplicitArguments) { "Choose a script or enter explicit command arguments." }
        return listOfNotNull(script?.toString())
    }
}
