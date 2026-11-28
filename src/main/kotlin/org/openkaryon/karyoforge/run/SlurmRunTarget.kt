package org.openkaryon.karyoforge.run

import com.intellij.execution.configurations.GeneralCommandLine
import org.openkaryon.karyoforge.remote.SlurmExecutionPlan
import org.openkaryon.karyoforge.remote.SlurmOptions
import java.nio.file.Path

internal object SlurmRunTarget {
    fun options(settings: ScriptRunOptions) = SlurmOptions(
        settings.slurmName.orEmpty(), settings.slurmPartition.orEmpty(), settings.slurmTime.orEmpty(),
        settings.slurmCpus, settings.slurmMemory.orEmpty(), settings.slurmLogs.orEmpty()
    )

    fun wrap(command: GeneralCommandLine, settings: ScriptRunOptions, work: Path, context: SshRunContext): ScriptRunPlan {
        val plan = SlurmExecutionPlan.create(context.profile, work, context.directory,
            listOf(requireNotNull(command.exePath)) + command.parametersList.list,
            command.environment.toMap(), settings.inheritEnvironment, options(settings))
        return ScriptRunPlan(plan.submitRequest().command(), slurm = plan)
    }
}
