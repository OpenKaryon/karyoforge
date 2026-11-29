package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.Driver
import com.intellij.driver.client.Remote
import com.intellij.driver.model.OnDispatcher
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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import kotlin.time.Duration.Companion.minutes

class VariantDefaultColumnsUiTest {
    @Test
    fun populatedAliasesAndSamplesAreDefaultsWhileHiddenAndEmptyFieldsStaySelectable() {
        val project = VmIde.project("native annotation column defaults")
        val header = "##fileformat=VCFv4.3\n" +
            listOf("SYMBOL", "Gene_Name", "Annotation", "Consequence", "CLNSIG", "REVEL").joinToString("") { "##INFO=<ID=$it,Number=1,Type=String>\n" } +
            "##FORMAT=<ID=GT,Number=1,Type=String>\n##FORMAT=<ID=DP,Number=1,Type=Integer>\n##FORMAT=<ID=AD,Number=R,Type=Integer>\n" +
            "#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\tFORMAT\tS2\tS1\n"
        val text = header + (1..205).joinToString("") { "chr1\t$it\tid$it\tA\tG\t20\tPASS\tGene_Name=GENE$it;Annotation=other;Consequence=missense_variant;CLNSIG=Pathogenic;REVEL=0.9\tGT:DP:AD\t0/1:15:10,5\t1/1:20:0,20\n" }
        val plain = project.resolve("defaults.vcf")
        val empty = project.resolve("empty.vcf.gz")
        Files.writeString(plain, text)
        GZIPOutputStream(Files.newOutputStream(empty)).use { it.write(header.toByteArray()) }
        val compressed = Files.readAllBytes(empty)
        val expected = listOf("CHROM", "POS", "REF", "ALT", "Gene_Name", "Consequence", "CLNSIG", "REVEL", "S2:DP", "S1:DP", "S2:Zygosity", "S2:VAF", "S1:Zygosity", "S1:VAF")
        VmIde.context("variant-column-defaults", project).runIdeWithDriver(runTimeout = 20.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            openOwnedFile(plain)
            selectVariantFilter()
            ideFrame {
                val status = x { byAccessibleName("Variant filter status") }
                status.shouldBe("Complete-source populated columns are ready", { nativeDocumentText().startsWith("205 / 205 matching records") }, 2.minutes)
                val grid = driver.cast(x { byAccessibleName("Variants") }.component, DefaultVariantGrid::class)
                assertEquals(expected, (0 until grid.getColumnCount()).map { grid.getColumnName(it) })
                assertEquals("GENE1", grid.getValueAt(0, 4))
                button { byVisibleText("Next page") }.click()
                status.shouldBe("Default columns survive ordinary paging", { nativeDocumentText().contains("showing 101–200") }, 1.minutes)
                assertEquals("GENE101", grid.getValueAt(0, 4))
                button { byVisibleText("Columns…") }.click()
            }
            ui.dialog({ byTitle("Variant Columns") }) {
                val list = driver.cast(x { byClass("JList") }.component, DefaultVariantList::class)
                val labels = (0 until list.getModel().getSize()).map { list.getModel().getElementAt(it) }
                assertTrue(labels.contains("SYMBOL (empty in this file)"))
                assertTrue(labels.contains("S2:VAF (derived)"))
                withContext(OnDispatcher.EDT) { list.setSelectedIndices(intArrayOf(2, 6)) }
                button { byVisibleText("OK") }.click()
            }
            ideFrame {
                val grid = driver.cast(x { byAccessibleName("Variants") }.component, DefaultVariantGrid::class)
                x { byAccessibleName("Variant filter status") }.shouldBe("Hidden fields can be selected explicitly", { nativeDocumentText().contains("showing 1–100") && grid.getColumnCount() == 2 }, 1.minutes)
                assertEquals(listOf("ID", "FILTER"), (0 until grid.getColumnCount()).map { grid.getColumnName(it) })
                assertEquals("id1", grid.getValueAt(0, 0))
                textField { byAccessibleName("Filter condition") }.text = "POS > 200"
                button { byVisibleText("Apply") }.click()
                x { byAccessibleName("Variant filter status") }.shouldBe("Hidden numeric fields remain filterable", { nativeDocumentText().startsWith("5 / 205 matching records") }, 1.minutes)
                comboBox { byAccessibleName("Sort column") }.selectItem("POS")
                button { byVisibleText("Sort descending") }.click()
                x { byAccessibleName("Variant filter status") }.shouldBe("Hidden fields remain sortable", { nativeDocumentText().contains("POS descending") }, 1.minutes)
                assertEquals("id205", grid.getValueAt(0, 0))
                button { byVisibleText("Reload") }.click()
                x { byAccessibleName("Variant filter status") }.shouldBe("Reload restores populated defaults", { nativeDocumentText().startsWith("205 / 205 matching records") && grid.getColumnCount() == expected.size }, 2.minutes)
                assertEquals(expected, (0 until grid.getColumnCount()).map { grid.getColumnName(it) })
            }
            openOwnedFile(empty)
            selectVariantFilter()
            ideFrame {
                x { byAccessibleName("Variant filter status") }.shouldBe("Empty gzip retains the fixed columns", { nativeDocumentText().startsWith("0 / 0 matching records") }, 2.minutes)
                val grid = driver.cast(x { byAccessibleName("Variants") }.component, DefaultVariantGrid::class)
                assertEquals(listOf("CHROM", "POS", "REF", "ALT"), (0 until grid.getColumnCount()).map { grid.getColumnName(it) })
                assertEquals(0, grid.getRowCount())
            }
        }
        assertEquals(text, Files.readString(plain))
        assertTrue(compressed.contentEquals(Files.readAllBytes(empty)))
        VmIde.assertNoConsentCrash()
        println("Ready: native populated aliases and sample defaults, explicit hidden columns, whole-result filtering/sorting, reload and empty gzip preserve source bytes")
    }
    private fun Driver.selectVariantFilter() {
        ideFrame {
            val status = x { byAccessibleName("Variant filter status") }
            awaitCondition("The native Variant Filter panel is present", 2.minutes) {
                if (status.present()) true else {
                    x { and(byClass("TabLabel"), byAccessibleName("Variant Filter")) }.shouldBe("The companion tab is ready", present, 1.minutes).click()
                    status.present()
                }
            }
        }
    }
}

@Remote("javax.swing.JTable")
interface DefaultVariantGrid {
    fun getColumnCount(): Int
    fun getRowCount(): Int
    fun getColumnName(index: Int): String
    fun getValueAt(row: Int, column: Int): String
}
@Remote("javax.swing.JList")
interface DefaultVariantList {
    fun getModel(): DefaultVariantListModel
    fun setSelectedIndices(indices: IntArray)
}
@Remote("javax.swing.ListModel")
interface DefaultVariantListModel {
    fun getSize(): Int
    fun getElementAt(index: Int): String
}
