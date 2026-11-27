package org.openkaryon.karyoforge.run

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.components.PathMacroManager
import java.nio.file.Files
import java.nio.file.Path

internal object SifRunTarget {
    fun arguments(command: GeneralCommandLine, options: ScriptRunOptions, macros: PathMacroManager, work: Path, image: String): List<String> {
        require("://" !in image) { "Select an existing local SIF; download images explicitly before running." }
        val mapping = macros.expandPath(options.linuxWorkingDirectory.orEmpty().trim())
        val bridged = mapping.isNotBlank()
        val linuxWork = (if (bridged) mapping else work.toString()).trimEnd('/').ifEmpty { "/" }
        require(linuxWork.startsWith('/') && linuxWork.none { it == ':' || it == ',' || it == '\u0000' }) {
            "Choose a native Linux working directory; for WSL supply its mapped directory explicitly."
        }
        val linuxImage = if (bridged && image.startsWith('/')) image else {
            val localImage = work.resolve(image).normalize()
            require(Files.isRegularFile(localImage)) { "Selected local SIF does not exist: $image" }
            if (bridged) {
                require(localImage.startsWith(work)) { "Choose the SIF's Linux host path when it is outside the mapped directory." }
                linuxWork.trimEnd('/') + "/" + work.relativize(localImage).toString().replace('\\', '/')
            } else localImage.toString()
        }
        val program = listOf(requireNotNull(command.exePath)) + command.parametersList.list
        val entries = command.environment.map { (name, value) -> "$name=$value" }
        // Two assignments select the runtimes' CSV parser instead of its single-pair
        // quote trimming. Repeating an identical assignment leaves the environment unchanged.
        val fields = if (entries.size == 1) entries + entries else entries
        val variables = if (fields.isEmpty()) emptyList() else
            listOf("--env", fields.joinToString(",") { "\"" + it.replace("\"", "\"\"") + "\"" })
        return listOf("exec", "--no-eval") +
            (if (options.inheritEnvironment) emptyList() else listOf("--cleanenv")) +
            listOf("--bind", linuxWork + ":" + ScriptRunTarget.ROOT, "--pwd", ScriptRunTarget.ROOT) +
            variables + listOf(linuxImage) + program
    }
}
