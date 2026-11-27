package org.openkaryon.karyoforge.run

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.components.PathMacroManager
import org.openkaryon.karyoforge.remote.RemoteHostProfile
import org.openkaryon.karyoforge.remote.RemoteHosts
import org.openkaryon.karyoforge.remote.RemoteShellArguments
import org.openkaryon.karyoforge.remote.SshExecutionPlan
import java.nio.file.Path
import java.util.UUID

internal data class SshRunContext(val profile: RemoteHostProfile, val directory: String)

internal object SshRunTarget {
    fun context(options: ScriptRunOptions, macros: PathMacroManager): SshRunContext {
        val id = runCatching { UUID.fromString(options.remoteProfileId.orEmpty()) }.getOrNull()
        val profile = RemoteHosts.getInstance().profiles().find { it.id() == id }
        requireNotNull(profile) { "Select a saved SSH host in the run editor." }
        val override = options.remoteWorkingDirectory.orEmpty().trim()
        val directory = if (override.isBlank()) profile.workingDirectory() else macros.expandPath(override)
        return SshRunContext(profile, RemoteShellArguments.directory(directory))
    }

    fun wrap(command: GeneralCommandLine, options: ScriptRunOptions, work: Path, context: SshRunContext): ScriptRunPlan {
        val plan = SshExecutionPlan.create(context.profile, work, context.directory,
            listOf(requireNotNull(command.exePath)) + command.parametersList.list,
            command.environment.toMap(), options.inheritEnvironment)
        return ScriptRunPlan(plan.startRequest().command(), ssh = plan)
    }
}
