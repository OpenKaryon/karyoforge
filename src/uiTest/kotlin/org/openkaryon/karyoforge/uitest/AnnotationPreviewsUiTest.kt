package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.Remote
import com.intellij.driver.model.OnDispatcher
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

class AnnotationPreviewsUiTest {
    @Test
    fun gffGtfAndBedKeepCoordinatesHeadersWarningsAndNativeText() {
        val project = VmIde.project("annotation previews")
        val gff = project.resolve("features.gff3")
        val gtf = project.resolve("features.gtf")
        val bed = project.resolve("intervals.bed")
        val record = "chr1\tsource\tgene\t0001\t9\t.\t+\t.\tID=gene1;Note=literal%20value\n"
        val gffSource = "##gff-version 3\n# <html> literal GFF header\n" + record.repeat(100) +
            "# later feature header\n" + record.repeat(101) + "##FASTA\n>embedded\nACGT\n"
        val gtfSource = "# literal GTF header\nchr1\tsource\texon\t0004\t9\t.\t-\t0\tgene_id \"g1\"; transcript_id \"t1\";\n"
        val bedSource = "track name=owned\nbrowser position chr1:1-9\n" +
            "chr1\t0\t9\tinterval\t42\t+\t1\t8\t1,2,3\t2\t4,5\t0,4\nchr1\t-1\t4\n"
        gff.writeText(gffSource); gtf.writeText(gtfSource); bed.writeText(bedSource)
        VmIde.context("annotation-previews", project).runIdeWithDriver(runTimeout = 15.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            openOwnedFile(gff)
            ideFrame {
                x { byVisibleText("GFF records 1–200") }.shouldBe("GFF opens its first feature page", present, 2.minutes)
                val details = x { byAccessibleName("Preview record details") }
                assertTrue(details.nativeDocumentText().contains("start: 0001\nend: 9"))
                assertTrue(details.nativeDocumentText().contains("attributes: ID=gene1;Note=literal%20value"))
                button { byVisibleText("Next page") }.click()
                x { contains(byVisibleText("GFF records 201–201")) }.shouldBe("GFF stops before embedded FASTA", present, 1.minutes)
                x { contains(byVisibleText("Embedded GFF FASTA begins here")) }.shouldBe("The feature boundary is explicit", present, 1.minutes)
                button { byVisibleText("Metadata / headers") }.click()
                val metadata = x { byAccessibleName("Preview metadata") }
                assertTrue(metadata.nativeDocumentText().contains("# <html> literal GFF header"))
                assertTrue(metadata.nativeDocumentText().contains("##FASTA"))
                button { byVisibleText("Previous page") }.click()
                x { byVisibleText("GFF records 1–200") }.shouldBe("Previous restores the original header snapshot", present, 1.minutes)
                assertTrue(!metadata.nativeDocumentText().contains("##FASTA"))
                button { byVisibleText("Record details") }.click()
                x { byVisibleText("Text") }.click()
                codeEditor { assertTrue(text.contains("##FASTA\n>embedded\nACGT")) }
            }
            openOwnedFile(gtf)
            ideFrame {
                x { byVisibleText("Preview") }.click()
                x { contains(byVisibleText("GTF records 1–1")) }.shouldBe("GTF has a native preview", present, 2.minutes)
                val details = x { byAccessibleName("Preview record details") }.nativeDocumentText()
                assertTrue(details.contains("start: 0004\nend: 9"))
                assertTrue(details.contains("attributes: gene_id \"g1\"; transcript_id \"t1\";"))
            }
            openOwnedFile(bed)
            ideFrame {
                x { byVisibleText("Preview") }.click()
                x { contains(byVisibleText("BED records 1–2")) }.shouldBe("BED keeps its interval rows", present, 2.minutes)
                val details = x { byAccessibleName("Preview record details") }
                assertTrue(details.nativeDocumentText().contains("chromStart: 0\nchromEnd: 9"))
                assertTrue(details.nativeDocumentText().contains("blockCount: 2\nblockSizes: 4,5\nblockStarts: 0,4"))
                val grid = driver.cast(x { byAccessibleName("Preview records") }.component, AnnotationPreviewGrid::class)
                withContext(OnDispatcher.EDT) { grid.setRowSelectionInterval(1, 1) }
                assertEquals("-1", grid.getValueAt(1, 1))
                assertTrue(details.nativeDocumentText().contains("Invalid coordinate interval"))
                button { byVisibleText("Metadata / headers") }.click()
                assertTrue(x { byAccessibleName("Preview metadata") }.nativeDocumentText().contains("browser position chr1:1-9"))
            }
        }
        assertEquals(gffSource, gff.readText()); assertEquals(gtfSource, gtf.readText()); assertEquals(bedSource, bed.readText())
        VmIde.assertNoConsentCrash()
        println("Ready: GFF GTF and BED preserved native text, source coordinates, header snapshots and explicit warnings")
    }
}

@Remote("javax.swing.JTable")
private interface AnnotationPreviewGrid {
    fun setRowSelectionInterval(start: Int, end: Int)
    fun getValueAt(row: Int, column: Int): String
}
