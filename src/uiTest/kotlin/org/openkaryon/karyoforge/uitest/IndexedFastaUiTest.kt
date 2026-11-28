package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.Remote
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.button
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.shouldBe
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class IndexedFastaUiTest {
    @Test
    fun existingFastaIndexQueriesAndZoomsInANativeTrackWithoutChangingSource() {
        val project = VmIde.project("indexed FASTA")
        val source = project.resolve("indexed.fa")
        val index = project.resolve("indexed.fa.fai")
        val original = ">chr1\n" + "acgtacgt\n".repeat(8)
        val originalIndex = "chr1\t64\t6\t8\t9\n"
        source.writeText(original)
        index.writeText(originalIndex)
        Files.setLastModifiedTime(index, Files.getLastModifiedTime(source))
        VmIde.context("indexed-fasta", project).runIdeWithDriver(runTimeout = 20.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            openOwnedFile(source)
            ideFrame {
                x { byVisibleText("Genome") }.shouldBe("The additional native Genome tab is available", present, 2.minutes).click()
                val canvas = driver.cast(x { byAccessibleName("Genome tracks") }.component, NativeGenomeTrack::class)
                val status = x { byAccessibleName("Genome query status") }
                val details = x { byAccessibleName("Genome record details") }
                assertEquals(0, canvas.getRecordCount())
                assertTrue(status.nativeDocumentText().contains("An existing .fai index is required"))
                textField { byAccessibleName("Genome locus") }.text = "chr1:5-12"
                button { byVisibleText("Query locus") }.click()
                status.shouldBe("The existing FAI query completes", { nativeDocumentText().startsWith("chr1:5-12 · 1 record") }, 1.minutes)
                assertEquals("chr1:5-12", canvas.getLocusText())
                assertEquals(1, canvas.getRecordCount())
                assertEquals("chr1", canvas.getSelectedName())
                assertTrue(details.nativeDocumentText().contains("ACGTACGT"))
                button { byVisibleText("Zoom in") }.click()
                status.shouldBe("Zoom in queries the smaller indexed locus", { nativeDocumentText().startsWith("chr1:7-10 · 1 record") }, 1.minutes)
                assertEquals("chr1:7-10", canvas.getLocusText())
                assertTrue(details.nativeDocumentText().contains("GTAC"))
                button { byVisibleText("Zoom out") }.click()
                status.shouldBe("Zoom out restores the indexed locus", { nativeDocumentText().startsWith("chr1:5-12 · 1 record") }, 1.minutes)
                Files.setLastModifiedTime(index, FileTime.fromMillis(Files.getLastModifiedTime(source).toMillis() - 10_000))
                button { byVisibleText("Query locus") }.click()
                status.shouldBe("A stale index reports an error", { nativeDocumentText().contains("older than") }, 1.minutes)
                assertEquals("chr1:5-12", canvas.getLocusText())
                assertTrue(details.nativeDocumentText().contains("ACGTACGT"))
                x { byVisibleText("Text") }.click()
                x { byVisibleText("Preview") }.click()
                x { contains(byVisibleText("FASTA records 1–1")) }.shouldBe("The existing preview remains available", present, 1.minutes)
            }
            assertEquals(original, source.readText())
            assertEquals(originalIndex, index.readText())
        }
        VmIde.assertNoConsentCrash()
        println("Ready: native indexed FASTA tracks queried, selected and zoomed; stale indexes retained the last result and Preview/Text remained available")
    }
}

@Remote("org.openkaryon.karyoforge.biology.genome.GenomeTrackView", plugin = "org.openkaryon.karyoforge")
interface NativeGenomeTrack {
    fun getRecordCount(): Int
    fun getLocusText(): String
    fun getSelectedName(): String
}
