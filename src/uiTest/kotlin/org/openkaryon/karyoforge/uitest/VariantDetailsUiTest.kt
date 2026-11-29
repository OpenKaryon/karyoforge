package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.Driver
import com.intellij.driver.client.Remote
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.ui.components.UiComponent
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.button
import com.intellij.driver.sdk.ui.components.elements.comboBox
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.shouldBe
import com.intellij.driver.sdk.ui.ui
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import kotlin.time.Duration.Companion.minutes

class VariantDetailsUiTest {
    @Test
    fun hiddenFieldsFollowSortedSourceRowsAndWideDetailsNavigateEveryField() {
        val project = VmIde.project("native complete variant details")
        val annotated = project.resolve("annotated.vcf")
        val source = requireNotNull(javaClass.getResourceAsStream("/variant/annotated.vcf")).use { it.readBytes() }
        Files.write(annotated, source)
        val wide = project.resolve("wide.vcf")
        val longValue = "é🙂".repeat(11000)
        val wideText = "##fileformat=VCFv4.3\n" + (0 until 300).joinToString("") { "##INFO=<ID=X$it,Number=1,Type=String>\n" } +
            "#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\nchr1\t1\t.\tA\tG\t.\tPASS\t" +
            (0 until 300).joinToString(";") { "X$it=${if (it == 0) longValue else "<html>literal$it"}" } + "\n"
        Files.writeString(wide, wideText)
        VmIde.context("variant-details", project).runIdeWithDriver(runTimeout = 20.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            openOwnedFile(annotated)
            selectVariantFilter()
            ideFrame {
                x { byAccessibleName("Variant filter status") }.shouldBe("All annotated records are ready", { detailText().startsWith("4 / 4 matching records") }, 2.minutes)
                button { byVisibleText("Columns…") }.click()
            }
            ui.dialog({ byTitle("Variant Columns") }) {
                val list = driver.cast(x { byClass("JList") }.component, ExportVariantList::class)
                withContext(OnDispatcher.EDT) { list.setSelectedIndices(intArrayOf(1)) }
                button { byVisibleText("OK") }.click()
            }
            ideFrame {
                val grid = driver.cast(x { byAccessibleName("Variants") }.component, DetailVariantGrid::class)
                x { byAccessibleName("Variant filter status") }.shouldBe("Only POS is selected", { detailText().startsWith("4 / 4 matching records") && grid.getColumnCount() == 1 }, 1.minutes)
                comboBox { byAccessibleName("Sort column") }.selectItem("POS")
                button { byVisibleText("Sort descending") }.click()
                x { byAccessibleName("Variant filter status") }.shouldBe("Complete result is sorted", { detailText().contains("POS descending") }, 1.minutes)
                assertEquals(1, grid.getColumnCount())
                withContext(OnDispatcher.EDT) { grid.setRowSelectionInterval(0, 0) }
                val details = x { byAccessibleName("Variant details") }
                details.shouldBe("Hidden fields belong to source record four", { detailText().contains("Source record 4\n") && detailText().contains("ID: model-four\n") && detailText().contains("NOTE: unclassified\n") }, 2.minutes)
                assertTrue(details.detailText().contains("S2:Zygosity: partial\n"))
                assertFalse(details.detailText().contains("S1:VAF:"))
                withContext(OnDispatcher.EDT) { grid.setRowSelectionInterval(1, 1); grid.setRowSelectionInterval(3, 3) }
                details.shouldBe("Rapid row changes retain only the latest source identity", { detailText().contains("Source record 1\n") && detailText().contains("ID: model-one\n") && detailText().contains("SYMBOL: GENE_B\n") }, 2.minutes)
                val text = details.detailText()
                assertTrue(text.indexOf("MANE_SELECT") < text.indexOf("CHROM:"))
                assertFalse(text.contains("model-four"))
                textField { byAccessibleName("Filter condition") }.text = "POS > 100"
                button { byVisibleText("Apply") }.click()
                x { byAccessibleName("Variant filter status") }.shouldBe("Filtering replaces the completed row context", { detailText().startsWith("3 / 4 matching records") }, 1.minutes)
                details.shouldBe("Prior details clear when the table changes", { detailText().isEmpty() }, 1.minutes)
            }
            openOwnedFile(wide)
            selectVariantFilter()
            ideFrame {
                x { byAccessibleName("Variant filter status") }.shouldBe("Wide source is ready", { detailText().startsWith("1 / 1 matching records") }, 2.minutes)
                val grid = driver.cast(x { byAccessibleName("Variants") }.component, DetailVariantGrid::class)
                assertEquals(4, grid.getColumnCount())
                withContext(OnDispatcher.EDT) { grid.setRowSelectionInterval(0, 0) }
                val details = x { byAccessibleName("Variant details") }
                val status = x { byAccessibleName("Variant detail status") }
                status.shouldBe("Details expose the first schema range", { detailText().contains("schema fields 1–64 of 307") }, 2.minutes)
                assertTrue(details.detailText().contains("[value clipped to 64 KiB]"))
                assertTrue(details.detailText().contains("X56: <html>literal56\n"))
                assertFalse(details.detailText().contains("X57:"))
                for (last in listOf(128, 192, 256, 307)) {
                    button { byVisibleText("Next fields") }.click()
                    status.shouldBe("Every schema range remains reachable", { detailText().contains("–$last of 307") }, 1.minutes)
                }
                assertTrue(details.detailText().contains("X299: <html>literal299\n"))
                button { byVisibleText("Previous fields") }.click()
                status.shouldBe("Previous fields restores the exact prior range", { detailText().contains("schema fields 193–256 of 307") }, 1.minutes)
                assertTrue(details.detailText().contains("X248: <html>literal248\n"))
                assertFalse(details.detailText().contains("X299:"))
            }
        }
        assertTrue(source.contentEquals(Files.readAllBytes(annotated)))
        assertEquals(wideText, Files.readString(wide))
        VmIde.assertNoConsentCrash()
        println("Ready: hidden complete annotation/sample details and transcript notes follow exact sorted source rows, reject stale row context, explicitly clip long values and navigate all 307 schema fields without modifying sources")
    }
    private fun UiComponent.detailText(): String = driver.withContext(OnDispatcher.EDT) { cast(component, DetailNativeText::class).getText() }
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
}

@Remote("javax.swing.JTable")
interface DetailVariantGrid {
    fun getColumnCount(): Int
    fun setRowSelectionInterval(first: Int, last: Int)
}
@Remote("javax.swing.text.JTextComponent")
interface DetailNativeText { fun getText(): String }
