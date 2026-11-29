package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.Driver
import com.intellij.driver.client.Remote
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.ui.components.UiComponent
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.button
import com.intellij.driver.sdk.ui.components.elements.comboBox
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.shouldBe
import com.intellij.driver.sdk.ui.ui
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.time.Duration.Companion.minutes

class VariantWidePagesUiTest {
    @Test
    fun wideClippedValuesKeepExactPreviousNavigationInSourceAndSortedViews() {
        val project = VmIde.project("wide variant pages")
        val source = project.resolve("wide.vcf")
        val value = "v".repeat(6000)
        Files.newBufferedWriter(source).use { output ->
            output.write("##fileformat=VCFv4.3\n")
            for (column in 0 until 80) output.write("##INFO=<ID=T$column,Number=1,Type=String>\n")
            output.write("#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\n")
            for (row in 1..20) {
                output.write("chr1\t$row\t.\tA\tG\t.\tPASS\t")
                for (column in 0 until 80) {
                    if (column > 0) output.write(";")
                    output.write("T$column=$value")
                }
                output.write("\n")
            }
        }
        val original = digest(source)
        VmIde.context("variant-wide-pages", project).runIdeWithDriver(runTimeout = 20.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            openOwnedFile(source)
            selectVariantFilter()
            ideFrame {
                val status = x { byAccessibleName("Variant filter status") }
                status.shouldBe("Import reads all twenty wide records", { nativeDocumentText().startsWith("20 / 20 matching records") }, 2.minutes)
                button { byVisibleText("Columns…") }.click()
                ui.dialog({ byTitle("Variant Columns") }) {
                    val list = driver.cast(x { byClass("JList") }.component, VariantColumnChoices::class)
                    withContext(OnDispatcher.EDT) { list.setSelectionInterval(7, 86) }
                    button { byVisibleText("OK") }.click()
                }
                status.shouldBe("The text budget ends the first page after six rows", { nativeDocumentText().contains("showing 1–6") }, 1.minutes)
                val grid = driver.cast(x { byAccessibleName("Variants") }.component, WideVariantGrid::class)
                assertEquals(6, grid.getRowCount())
                button { byVisibleText("Next page") }.click()
                status.shouldBe("Second wide page is complete", { nativeDocumentText().contains("showing 7–12") }, 1.minutes)
                button { byVisibleText("Next page") }.click()
                status.shouldBe("Third wide page is complete", { nativeDocumentText().contains("showing 13–18") }, 1.minutes)
                button { byVisibleText("Previous page") }.click()
                status.shouldBe("Previous returns to the immediately preceding partial page", { nativeDocumentText().contains("showing 7–12") }, 1.minutes)
                withContext(OnDispatcher.EDT) { grid.setRowSelectionInterval(0, 0) }
                val details = x { byAccessibleName("Variant details") }
                details.shouldBe("Complete hidden fields follow source record seven", { fullDetailText().startsWith("Source record 7\n") && fullDetailText().contains("T0: $value\n") }, 2.minutes)
                assertEquals(4096, grid.getValueAt(0, 0).length)
                assertTrue(!details.fullDetailText().contains("[clipped to 4 KiB]"))
                button { byVisibleText("First page") }.click()
                status.shouldBe("First page is explicit", { nativeDocumentText().contains("showing 1–6") }, 1.minutes)
                comboBox { byAccessibleName("Sort column") }.selectItem("POS")
                button { byVisibleText("Sort descending") }.click()
                status.shouldBe("Hidden sort column orders the complete result", { nativeDocumentText().contains("POS descending") && nativeDocumentText().contains("showing 1–6") }, 1.minutes)
                withContext(OnDispatcher.EDT) { grid.setRowSelectionInterval(0, 0) }
                details.shouldBe("Sorted details follow source record twenty", { fullDetailText().startsWith("Source record 20\n") && fullDetailText().contains("T0: $value\n") }, 2.minutes)
                button { byVisibleText("Next page") }.click()
                status.shouldBe("Sorted second page is complete", { nativeDocumentText().contains("showing 7–12") }, 1.minutes)
                button { byVisibleText("Next page") }.click()
                status.shouldBe("Sorted third page is complete", { nativeDocumentText().contains("showing 13–18") }, 1.minutes)
                button { byVisibleText("Previous page") }.click()
                status.shouldBe("Sorted previous preserves match ordinals under the text budget", { nativeDocumentText().contains("showing 7–12") }, 1.minutes)
                withContext(OnDispatcher.EDT) { grid.setRowSelectionInterval(0, 0) }
                details.shouldBe("Sorted previous details follow source record fourteen", { fullDetailText().startsWith("Source record 14\n") && fullDetailText().contains("T0: $value\n") }, 2.minutes)
            }
        }
        assertTrue(original.contentEquals(digest(source)))
        VmIde.assertNoConsentCrash()
        println("Ready: wide literal values retain bounded table prefixes, complete owned row details, exact previous/first pages and complete-result ordering through native controls")
    }
    private fun Driver.selectVariantFilter() {
        ideFrame {
            val status = x { byAccessibleName("Variant filter status") }
            awaitCondition("The native Variant Filter panel is selected", 2.minutes) {
                if (status.present()) true else {
                    x { and(byClass("TabLabel"), byAccessibleName("Variant Filter")) }.shouldBe("The companion tab is ready", present, 1.minutes).click()
                    status.present()
                }
            }
        }
    }
    private fun UiComponent.fullDetailText(): String = driver.withContext(OnDispatcher.EDT) { cast(component, WideNativeText::class).getText() }
    private fun digest(path: java.nio.file.Path): ByteArray = Files.newInputStream(path).use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        digest.digest()
    }
}

@Remote("javax.swing.JList")
private interface VariantColumnChoices { fun setSelectionInterval(first: Int, last: Int) }

@Remote("javax.swing.JTable")
private interface WideVariantGrid {
    fun getRowCount(): Int
    fun getValueAt(row: Int, column: Int): String
    fun setRowSelectionInterval(first: Int, last: Int)
}

@Remote("javax.swing.text.JTextComponent")
private interface WideNativeText { fun getText(): String }
