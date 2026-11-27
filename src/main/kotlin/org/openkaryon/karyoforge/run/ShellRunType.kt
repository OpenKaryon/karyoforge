package org.openkaryon.karyoforge.run

import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationTypeBase
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RunProfile
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RunnerSettings
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.GenericProgramRunner
import com.intellij.execution.runners.executeState
import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project

class ShellRunType : ConfigurationTypeBase(
    ID, "KaryoForge Shell pipeline", "Run a local Shell pipeline", AllIcons.RunConfigurations.Application
) {
    init {
        addFactory(object : ConfigurationFactory(this) {
            override fun getId(): String = "Shell pipeline"

            override fun getOptionsClass(): Class<ShellRunOptions> = ShellRunOptions::class.java

            override fun createTemplateConfiguration(project: Project): RunConfiguration =
                ShellRunConfiguration(project, this, "Shell pipeline").apply { options.script = "pipeline.sh" }
        })
    }

    companion object {
        const val ID = "org.openkaryon.karyoforge.run.shell"
    }
}

class ShellProgramRunner : GenericProgramRunner<RunnerSettings>() {
    override fun getRunnerId(): String = "org.openkaryon.karyoforge.run.local"

    override fun canRun(executorId: String, profile: RunProfile): Boolean =
        executorId == DefaultRunExecutor.EXECUTOR_ID && profile is ShellRunConfiguration

    override fun doExecute(state: RunProfileState, environment: ExecutionEnvironment) =
        executeState(state, environment, this)
}
