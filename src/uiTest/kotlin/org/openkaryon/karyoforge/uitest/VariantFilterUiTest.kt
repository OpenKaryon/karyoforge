package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.Remote
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.button
import com.intellij.driver.sdk.ui.components.elements.checkBox
import com.intellij.driver.sdk.ui.components.elements.comboBox
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.shouldBe
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import kotlin.time.Duration.Companion.minutes

class VariantFilterUiTest {
    @Test
    fun nativeVariantFilteringKeepsCompletedPagesAndSharesPlainAndGzipEditors() {
        val project = VmIde.project("native variant filters")
        val source = "##fileformat=VCFv4.2\n" +
            "##INFO=<ID=REVEL,Number=1,Type=Float,Description=\"REVEL\">\n" +
            "#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\n" +
            (1..205).joinToString("") { index -> "chr1\t$index\t.\tA\tG\t20\t${if (index % 2 == 0) "PASS" else "LowQual"}\tREVEL=${if (index > 200) "0.9" else "0.1"}\n" }
        val plain = project.resolve("annotated.vcf")
        val gzip = project.resolve("annotated.vcf.gz")
        Files.writeString(plain, source)
        GZIPOutputStream(Files.newOutputStream(gzip)).use { it.write(source.toByteArray()) }
        val originalGzip = Files.readAllBytes(gzip)
        VmIde.context("variant-filter", project).runIdeWithDriver(runTimeout = 20.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            openOwnedFile(plain)
            ideFrame {
                x { byVisibleText("Variant Filter") }.shouldBe("VCF exposes its native filtering tab", present, 2.minutes).click()
                val status = x { byAccessibleName("Variant filter status") }
                status.shouldBe("Initial import exposes every source row", { nativeDocumentText().startsWith("205 / 205 matching records") }, 2.minutes)
                val grid = driver.cast(x { byAccessibleName("Variants") }.component, VariantFilterGrid::class)
                assertEquals(100, grid.getRowCount())
                assertEquals("1", grid.getValueAt(0, 1))
                button { byVisibleText("Next page") }.click()
                status.shouldBe("Second page starts at the next match ordinal", { nativeDocumentText().contains("showing 101–200") }, 1.minutes)
                assertEquals("101", grid.getValueAt(0, 1))
                comboBox { byAccessibleName("Sort column") }.selectItem("POS")
                button { byVisibleText("Sort descending") }.click()
                status.shouldBe("Sorting starts at the largest match across the complete source", { nativeDocumentText().startsWith("205 / 205 matching records") && nativeDocumentText().contains("POS descending") }, 1.minutes)
                assertEquals("205", grid.getValueAt(0, 1))
                button { byVisibleText("Next page") }.click()
                status.shouldBe("Sorted next page addresses complete-result ordinals", { nativeDocumentText().contains("showing 101–200") }, 1.minutes)
                assertEquals("105", grid.getValueAt(0, 1))
                button { byVisibleText("Previous page") }.click()
                status.shouldBe("Sorted previous page returns to the first match", { nativeDocumentText().contains("showing 1–100") }, 1.minutes)
                assertEquals("205", grid.getValueAt(0, 1))
                textField { byAccessibleName("Filter condition") }.text = "POS > 200"
                button { byVisibleText("Apply") }.click()
                status.shouldBe("Free condition filters the complete source", { nativeDocumentText().startsWith("5 / 205 matching records") }, 1.minutes)
                assertEquals(5, grid.getRowCount())
                assertEquals("205", grid.getValueAt(0, 1))
                assertTrue(status.nativeDocumentText().contains("POS descending"))
                button { byVisibleText("Sort ascending") }.click()
                status.shouldBe("Direction changes preserve the filtered selection", { nativeDocumentText().contains("POS ascending") }, 1.minutes)
                assertEquals("201", grid.getValueAt(0, 1))
                checkBox { byVisibleText("Passed variant caller filters") }.check()
                button { byVisibleText("Apply") }.click()
                status.shouldBe("Selected preset and free condition are combined with AND", { nativeDocumentText().startsWith("2 / 205 matching records") }, 1.minutes)
                assertEquals("202", grid.getValueAt(0, 1))
                button { byVisibleText("Source order") }.click()
                status.shouldBe("Source order keeps the accepted condition and caller preset", { nativeDocumentText().startsWith("2 / 205 matching records") && nativeDocumentText().contains("Order: source") }, 1.minutes)
                assertEquals("202", grid.getValueAt(0, 1))
                textField { byAccessibleName("Filter condition") }.text = "POS ~ '['"
                button { byVisibleText("Apply") }.click()
                status.shouldBe("Owned regex diagnostics retain the accepted result", { nativeDocumentText().contains("last completed page") && nativeDocumentText().contains("failed or stopped") }, 1.minutes)
                assertEquals(2, grid.getRowCount())
                assertEquals("202", grid.getValueAt(0, 1))
                x { byVisibleText("Preview") }.click()
                x { byAccessibleName("Preview records") }.shouldBe("The existing literal preview stays available", present, 1.minutes)
                x { byVisibleText("Text") }.shouldBe("The existing text editor stays available", present, 1.minutes).click()
            }
            openOwnedFile(gzip)
            ideFrame {
                x { byVisibleText("Variant Filter") }.shouldBe("Gzip exposes the same native filter workflow", present, 1.minutes).click()
                val status = x { byAccessibleName("Variant filter status") }
                status.shouldBe("Gzip imports all source records", { nativeDocumentText().startsWith("205 / 205 matching records") }, 2.minutes)
                checkBox { byVisibleText("REVEL score ≥ 0.644") }.check()
                button { byVisibleText("Apply") }.click()
                status.shouldBe("Annotation preset reads real REVEL values", { nativeDocumentText().startsWith("5 / 205 matching records") }, 1.minutes)
                val grid = driver.cast(x { byAccessibleName("Variants") }.component, VariantFilterGrid::class)
                assertEquals(5, grid.getRowCount())
                assertEquals("201", grid.getValueAt(0, 1))
                x { byVisibleText("Preview") }.click()
                x { byAccessibleName("Preview records") }.shouldBe("The compressed preview remains available", present, 1.minutes)
            }
        }
        assertEquals(source, Files.readString(plain))
        assertTrue(originalGzip.contentEquals(Files.readAllBytes(gzip)))
        assertFalse(Files.exists(project.resolve("annotated.vcf.tbi")))
        VmIde.assertNoConsentCrash()
        println("Ready: native VCF/gzip filter controls, complete-source conditions, annotation presets, bounded pages and owned regex failure preserve source bytes and existing editors")
    }
}

@Remote("javax.swing.JTable")
private interface VariantFilterGrid {
    fun getRowCount(): Int
    fun getValueAt(row: Int, column: Int): String
}
