package org.openkaryon.karyoforge.uitest

import com.intellij.driver.sdk.ui.components.common.codeEditor
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.button
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.shouldBe
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class LogPreviewsUiTest {
    @Test
    fun logTailUsesExplicitSnapshotsAndKeepsNativeText() {
        val project = VmIde.project("log previews")
        val log = project.resolve("execution.log")
        val out = project.resolve("execution.out")
        val err = project.resolve("execution.err")
        val source = "prefix line\n".repeat(12000) + "owned final line\n"
        log.writeText(source)
        out.writeText("stdout line\n")
        err.writeText("stderr line\n")
        VmIde.context("log-previews", project).runIdeWithDriver(runTimeout = 15.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            openOwnedFile(log)
            ideFrame {
                x { byVisibleText("LOG records 1–200") }.shouldBe("The first saved log page opens", present, 2.minutes)
                val details = x { byAccessibleName("Preview record details") }
                assertTrue(details.nativeDocumentText().contains("Record 1 · Byte 0\nLine / record: 1\nText: prefix line"))
                button { byVisibleText("Next page") }.click()
                x { byVisibleText("LOG records 201–400") }.shouldBe("Ordinary log paging keeps absolute line numbers", present, 1.minutes)
                button { byVisibleText("Tail 64 KiB") }.click()
                x { byVisibleText("LOG records 1–200") }.shouldBe("Tail starts a new bounded snapshot", present, 1.minutes)
                assertTrue(!details.nativeDocumentText().contains("Record 1 · Byte 0\n"))
                button { byVisibleText("Metadata / headers") }.click()
                assertTrue(x { byAccessibleName("Preview metadata") }.nativeDocumentText().contains("line numbers are relative to this window"))
                button { byVisibleText("Reload preview") }.click()
                x { byVisibleText("LOG records 1–200") }.shouldBe("Reload returns to the saved beginning", present, 1.minutes)
                assertTrue(details.nativeDocumentText().contains("Record 1 · Byte 0\n"))
                x { byVisibleText("Text") }.click()
                codeEditor { assertTrue(text.endsWith("owned final line\n")) }
            }
            for ((file, expected) in listOf(out to "stdout line", err to "stderr line")) {
                openOwnedFile(file)
                ideFrame {
                    x { byVisibleText("Preview") }.click()
                    x { contains(byVisibleText("LOG records 1–1")) }.shouldBe("The log provider owns out and err previews", present, 2.minutes)
                    assertTrue(x { byAccessibleName("Preview record details") }.nativeDocumentText().contains("Text: $expected"))
                    button { byVisibleText("Tail 64 KiB") }.click()
                    x { byVisibleText("Metadata / headers") }.shouldBe("Small tail snapshots keep their metadata", present, 1.minutes)
                }
            }
        }
        assertEquals(source, log.readText())
        assertEquals("stdout line\n", out.readText()); assertEquals("stderr line\n", err.readText())
        VmIde.assertNoConsentCrash()
        println("Ready: LOG OUT and ERR preserved native text, explicit Tail snapshots and saved source bytes")
    }
}
