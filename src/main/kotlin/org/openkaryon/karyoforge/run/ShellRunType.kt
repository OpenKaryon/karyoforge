package org.openkaryon.karyoforge.run

import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationTypeBase
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project

class ShellRunType : ConfigurationTypeBase(
    ID, "KaryoForge Shell pipeline", "Run a Shell pipeline using the selected run target", AllIcons.RunConfigurations.Application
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
