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
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import kotlin.time.Duration.Companion.minutes

class VariantExportUiTest {
    private val header = "##fileformat=VCFv4.3\n##INFO=<ID=T,Number=1,Type=String>\n#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\n"

    @Test
    fun nativeSaveDialogsExportCompleteSortedTsvAndOriginalSourceOrderVcf() {
        val project = VmIde.project("native complete variant exports")
        val suffix = "x".repeat(6000) + "%09tab%0Aline"
        val source = project.resolve("export-source.vcf")
        val text = header + (1..205).joinToString("") { "chr1\t$it\t.\tA\tG\t.\tPASS\tT=record$it$suffix\n" }
        Files.writeString(source, text)
        val original = digest(source)
        val tsv = project.resolve("complete.tsv")
        Files.writeString(tsv, "previous result")
        VmIde.context("variant-export", project).runIdeWithDriver(runTimeout = 20.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            openOwnedFile(source)
            selectVariantFilter()
            ideFrame {
                val status = x { byAccessibleName("Variant filter status") }
                status.shouldBe("All source records are ready", { nativeDocumentText().startsWith("205 / 205 matching records") }, 2.minutes)
                button { byVisibleText("Columns…") }.click()
            }
            ui.dialog({ byTitle("Variant Columns") }) {
                val list = driver.cast(x { byClass("JList") }.component, ExportVariantList::class)
                withContext(OnDispatcher.EDT) { list.setSelectedIndices(intArrayOf(1, 7)) }
                button { byVisibleText("OK") }.click()
            }
            ideFrame {
                val status = x { byAccessibleName("Variant filter status") }
                status.shouldBe("Selected columns are ready", { nativeDocumentText().startsWith("205 / 205 matching records") }, 1.minutes)
                comboBox { byAccessibleName("Sort column") }.selectItem("POS")
                button { byVisibleText("Sort descending") }.click()
                status.shouldBe("Complete result is descending", { nativeDocumentText().contains("POS descending") }, 1.minutes)
                val table = driver.cast(x { byAccessibleName("Variants") }.component, ExportVariantGrid::class)
                withContext(OnDispatcher.EDT) { table.moveColumn(0, 1) }
                assertEquals("T", table.getColumnName(0))
                assertEquals(100, table.getRowCount())
                button { byVisibleText("Export TSV…") }.click()
            }
            saveVariantDialog("Export Variants as TSV", "export-source.filtered.tsv", "complete.tsv", replace = true)
            ideFrame {
                val status = x { byAccessibleName("Variant filter status") }
                status.shouldBe("The whole result exports through the native save dialog", { nativeDocumentText().startsWith("Exported 205 matching records") }, 2.minutes)
                val lines = Files.readAllLines(tsv)
                assertEquals(206, lines.size)
                assertEquals("T\tPOS", lines.first())
                assertEquals("record205" + "x".repeat(6000) + " tab line\t205", lines[1])
                assertEquals("record1" + "x".repeat(6000) + " tab line\t1", lines.last())
                textField { byAccessibleName("Filter condition") }.text = "POS > 200"
                button { byVisibleText("Apply") }.click()
                status.shouldBe("Accepted subset retains its sort", { nativeDocumentText().startsWith("5 / 205 matching records") && nativeDocumentText().contains("POS descending") }, 1.minutes)
                textField { byAccessibleName("Filter condition") }.text = "POS < 0"
                button { byVisibleText("Export VCF…") }.click()
            }
            saveVariantDialog("Export Variants as VCF", "export-source.filtered.vcf", "subset.vcf.gz")
            ideFrame {
                val status = x { byAccessibleName("Variant filter status") }
                status.shouldBe("BGZF exports the accepted subset", { nativeDocumentText().startsWith("Exported 5 matching records") }, 2.minutes)
                val compressed = project.resolve("subset.vcf.gz")
                val prefix = Files.newInputStream(compressed).use { it.readNBytes(18) }
                assertEquals(31, prefix[0].toInt() and 255)
                assertEquals('B'.code, prefix[12].toInt())
                assertEquals('C'.code, prefix[13].toInt())
                val vcf = GZIPInputStream(Files.newInputStream(compressed)).use { it.readAllBytes().toString(Charsets.UTF_8) }
                assertTrue(vcf.contains("##KaryoForgeFilter=\"POS > 200\"\n#CHROM"))
                val rows = vcf.lineSequence().filter { it.isNotEmpty() && !it.startsWith("#") }.toList()
                assertEquals((201..205).map { it.toString() }, rows.map { it.split('\t')[1] })
                assertTrue(rows.first().endsWith("T=record201$suffix"))
                assertFalse(vcf.contains("POS < 0"))
                button { byVisibleText("Export VCF…") }.click()
            }
            saveVariantDialog("Export Variants as VCF", "export-source.filtered.vcf", "subset.vcf")
            ideFrame { x { byAccessibleName("Variant filter status") }.shouldBe("Plain VCF also exports the accepted source-order subset", { nativeDocumentText().startsWith("Exported 5 matching records") }, 2.minutes) }
            assertTrue(Files.readString(project.resolve("subset.vcf")).contains("##KaryoForgeFilter=\"POS > 200\""))
        }
        assertTrue(original.contentEquals(digest(source)))
        VmIde.assertNoConsentCrash()
        println("Ready: native save dialogs export the complete sorted and dragged-column TSV plus exact source-order VCF/BGZF from the accepted filter")
    }

    @Test
    fun cancelChooserAndStopActiveWorkerPreserveThePreviousTargetAndSource() {
        val project = VmIde.project("cancel owned variant export")
        val source = project.resolve("heavy.vcf")
        Files.newBufferedWriter(source).use { writer ->
            writer.write(header)
            val value = "ACGT".repeat(250)
            for (row in 1..150000) writer.write("chr1\t$row\t.\tA\tG\t.\tPASS\tT=$value\n")
        }
        val original = digest(source)
        val target = project.resolve("heavy.filtered.vcf.gz")
        Files.writeString(target, "previous compressed result")
        val context = VmIde.context("variant-export-cancel", project)
        context.runIdeWithDriver(runTimeout = 20.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            openOwnedFile(source)
            selectVariantFilter()
            ideFrame {
                x { byAccessibleName("Variant filter status") }.shouldBe("Large source imports with bounded workers", { nativeDocumentText().startsWith("150000 / 150000 matching records") }, 4.minutes)
                button { byVisibleText("Export VCF…") }.click()
            }
            ui.dialog({ byTitle("Export Variants as VCF") }) { button { byVisibleText("Cancel") }.click() }
            assertFalse(Files.exists(project.resolve("heavy.filtered.vcf")))
            ideFrame { button { byVisibleText("Export VCF…") }.click() }
            saveVariantDialog("Export Variants as VCF", "heavy.filtered.vcf", "heavy.filtered.vcf.gz", replace = true)
            val cache = context.paths.systemDir.resolve("karyoforge/variant-cache")
            awaitCondition("The owned worker has started writing its cache artifact", 2.minutes) {
                Files.exists(cache) && Files.walk(cache).use { paths -> paths.anyMatch { it.fileName.toString().startsWith("export-") && Files.isRegularFile(it) && Files.size(it) > 65536 } }
            }
            ideFrame {
                button { byVisibleText("Stop") }.click()
                x { byAccessibleName("Variant filter status") }.shouldBe("Stop retains the completed table", { nativeDocumentText().startsWith("Stopped.") }, 1.minutes)
                val table = driver.cast(x { byAccessibleName("Variants") }.component, ExportVariantGrid::class)
                assertEquals(100, table.getRowCount())
            }
            awaitCondition("The exact worker artifact is reclaimed", 1.minutes) {
                Files.walk(cache).use { paths -> paths.noneMatch { it.fileName.toString().startsWith("export-") } }
            }
            assertEquals("previous compressed result", Files.readString(target))
            Files.list(project).use { paths -> assertFalse(paths.anyMatch { it.fileName.toString().startsWith(".karyoforge-export-") }) }
        }
        assertTrue(original.contentEquals(digest(source)))
        VmIde.assertNoConsentCrash()
        println("Ready: native chooser cancellation and Stop during a real export preserve the prior target, completed table and original source")
    }

    private fun Driver.selectVariantFilter() {
        ideFrame {
            val status = x { byAccessibleName("Variant filter status") }
            awaitCondition("The native Variant Filter tab is selected", 2.minutes) {
                if (status.present()) true else {
                    x { and(byClass("TabLabel"), byAccessibleName("Variant Filter")) }
                        .shouldBe("The native companion tab is ready", present, 1.minutes).click()
                    status.present()
                }
            }
        }
    }

    private fun Driver.saveVariantDialog(title: String, defaultName: String, name: String, replace: Boolean = false) {
        ui.dialog({ byTitle(title) }) {
            val field = xx { byClass("JTextField") }.list().single { it.nativeDocumentText() == defaultName }
            val text = driver.cast(field.component, ExportVariantText::class)
            withContext(OnDispatcher.EDT) { text.setText(name) }
            button { byVisibleText("OK") }.click()
        }
        if (replace) ui.dialog({ byTitle("Confirm Save as") }) { button { byVisibleText("Yes") }.click() }
    }

    private fun digest(path: Path): ByteArray = Files.newInputStream(path).use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
        digest.digest()
    }
}

@Remote("javax.swing.JTable")
interface ExportVariantGrid {
    fun getRowCount(): Int
    fun getColumnName(index: Int): String
    fun moveColumn(from: Int, to: Int)
}

@Remote("javax.swing.JList")
interface ExportVariantList { fun setSelectedIndices(indices: IntArray) }

@Remote("javax.swing.JTextField")
interface ExportVariantText { fun setText(text: String) }
