package org.openkaryon.karyoforge.uitest

import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.button
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.shouldBe
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readBytes
import kotlin.time.Duration.Companion.minutes

class IndexedGenomicTextUiTest {
    @Test
    fun realTabixFormatsQueryTheirOwnTracksAndKeepTheLastResultAfterIndexDeletion() {
        val project = VmIde.project("indexed genomic text")
        val cases = listOf(
            Triple("intervals-tbi.bed.bgz", "tbi", 2), Triple("variants-csi.vcf.bgz", "csi", 2),
            Triple("annotations-tbi.gff3.bgz", "tbi", 1), Triple("annotations-csi.gtf.bgz", "csi", 1)
        )
        val original = mutableMapOf<Path, ByteArray>()
        for ((name, kind) in cases) {
            for (relative in listOf(name, "$name.$kind")) {
                val path = project.resolve(if (relative == "annotations-csi.gtf.bgz.csi") "annotations-csi.gtf.csi" else relative)
                val bytes = resource(relative)
                Files.write(path, bytes)
                original[path] = bytes
            }
            Files.setLastModifiedTime(project.resolve(indexName(name, kind)), Files.getLastModifiedTime(project.resolve(name)))
        }
        VmIde.context("indexed-genomic-text", project).runIdeWithDriver(runTimeout = 20.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            for ((name, kind, count) in cases) {
                openOwnedFile(project.resolve(name))
                ideFrame {
                    x { byVisibleText("Genome") }.shouldBe("The indexed text Genome tab is registered", present, 2.minutes).click()
                    val canvas = driver.cast(x { byAccessibleName("Genome tracks") }.component, NativeGenomeTrack::class)
                    val status = x { byAccessibleName("Genome query status") }
                    assertEquals(0, canvas.getRecordCount())
                    assertTrue(status.nativeDocumentText().contains("existing .tbi or text .csi"))
                    textField { byAccessibleName("Genome locus") }.text = "chr1:10-12"
                    button { byVisibleText("Query locus") }.click()
                    status.shouldBe("The actual tabix index returns its overlapping records", { nativeDocumentText().startsWith("chr1:10-12 · $count record") }, 1.minutes)
                    assertTrue(status.nativeDocumentText().contains("Tabix ${kind.uppercase()} indexed chunk query"))
                    assertEquals(count, canvas.getRecordCount())
                    val expected = String(resource("$name.expected.txt"), Charsets.UTF_8).lineSequence().first()
                    assertTrue(x { byAccessibleName("Genome record details") }.nativeDocumentText().contains(expected))
                    x { byVisibleText("Preview") }.click()
                    x { byAccessibleName("Preview records") }.shouldBe("The saved record preview remains available", present, 1.minutes)
                }
            }
            val (last, kind, count) = cases.last()
            ideFrame {
                x { byVisibleText("Genome") }.click()
                Files.delete(project.resolve(indexName(last, kind)))
                button { byVisibleText("Query locus") }.click()
                val status = x { byAccessibleName("Genome query status") }
                status.shouldBe("A deleted index is reported without replacing it", { nativeDocumentText().contains("existing .tbi or text .csi") }, 1.minutes)
                val canvas = driver.cast(x { byAccessibleName("Genome tracks") }.component, NativeGenomeTrack::class)
                assertEquals(count, canvas.getRecordCount())
                assertEquals("chr1:10-12", canvas.getLocusText())
            }
            for ((path, bytes) in original) {
                if (path == project.resolve(indexName(last, kind))) assertFalse(Files.exists(path))
                else assertTrue(bytes.contentEquals(path.readBytes()))
            }
            assertFalse(Files.exists(project.resolve("$last.tbi")))
            assertFalse(Files.exists(project.resolve("$last.fai")))
        }
        VmIde.assertNoConsentCrash()
        println("Ready: real TBI/CSI VCF BED GFF and GTF tracks matched tabix records, preserved previews and source bytes, and retained the last result after index deletion")
    }
    private fun indexName(name: String, kind: String): String = if (name == "annotations-csi.gtf.bgz") "annotations-csi.gtf.csi" else "$name.$kind"
    private fun resource(name: String): ByteArray = requireNotNull(javaClass.getResourceAsStream("/genome/tabix/$name")).use { it.readBytes() }
}
