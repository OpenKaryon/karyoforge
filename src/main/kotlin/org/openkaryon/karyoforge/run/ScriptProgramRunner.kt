package org.openkaryon.karyoforge.run

import com.intellij.execution.configurations.RunProfile
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RunnerSettings
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.GenericProgramRunner
import com.intellij.execution.runners.executeState

class ScriptProgramRunner : GenericProgramRunner<RunnerSettings>() {
    override fun getRunnerId(): String = "org.openkaryon.karyoforge.run.local"

    override fun canRun(executorId: String, profile: RunProfile): Boolean =
        executorId == DefaultRunExecutor.EXECUTOR_ID && profile is ScriptRunConfiguration

    override fun doExecute(state: RunProfileState, environment: ExecutionEnvironment) =
        executeState(state, environment, this)
}
