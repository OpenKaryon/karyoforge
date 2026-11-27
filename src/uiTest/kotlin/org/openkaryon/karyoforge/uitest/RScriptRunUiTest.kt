package org.openkaryon.karyoforge.uitest

import com.intellij.driver.sdk.getRunContentManager
import com.intellij.driver.sdk.singleProject
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Test
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class RScriptRunUiTest {
    @Test
    fun createsAndRunsAnRScriptInTheNativeRunWindow() {
        val project = VmIde.project("R script run")
        val script = project.resolve("owned R scripts").createDirectories().resolve("main.R")
        script.writeText("""
            args <- commandArgs(trailingOnly = TRUE)
            stopifnot(identical(args, c("two words", "literal;$()", "")))
            writeLines("owned R result", "r-result.txt")
            cat("Owned R script finished")
        """.trimIndent() + "\n")
        val executable = VmIde.fixtures.resolve("r-runtime/bin/x64/Rscript.exe")
        check(executable.exists()) { "Provide the Windows R runtime through rScriptGuiRuntimeDirectory" }
        val result = project.resolve("r-result.txt")
        VmIde.context("r-script-run", project).runIdeWithDriver(runTimeout = 12.minutes).useDriverAndCloseIde {
            waitForPythonIndexing()
            runLocalScriptFromSettings(
                type = "KaryoForge R script",
                fieldPrefix = "rScriptRun",
                command = "\"" + executable.toAbsolutePath() + "\" --vanilla",
                script = "owned R scripts/main.R",
                arguments = "\"two words\" \"literal;\$()\" \"\""
            )
            val console = getRunContentManager(singleProject())
            awaitCondition("The R script finishes in the native console") {
                result.exists() && console.getSelectedContent()?.getProcessHandler()?.isProcessTerminated() == true
            }
            check(result.readText().trim() == "owned R result") { "R must write its result in the project directory" }
            println("Ready: R received literal arguments and wrote the owned result")
        }
        VmIde.assertNoConsentCrash()
    }
}
