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

class IndexedBamUiTest {
    @Test
    fun actualBaiAndCsiTracksRemainReadOnlyAndKeepTheLastResultWhenTheirIndexDisappears() {
        val project = VmIde.project("indexed BAM tracks")
        val original = mutableMapOf<Path, ByteArray>()
        for (kind in listOf("bai", "csi")) {
            val source = project.resolve("reads-$kind.bam")
            val index = project.resolve(if (kind == "csi") "reads-csi.csi" else "reads-bai.bam.bai")
            Files.write(source, resource("alignment.bam"))
            Files.write(index, resource("alignment.bam.$kind"))
            Files.setLastModifiedTime(index, Files.getLastModifiedTime(source))
            original[source] = source.readBytes()
            original[index] = index.readBytes()
        }
        VmIde.context("indexed-bam", project).runIdeWithDriver(runTimeout = 20.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            for (kind in listOf("bai", "csi")) {
                openOwnedFile(project.resolve("reads-$kind.bam"))
                ideFrame {
                    val tracks = x { byAccessibleName("Genome tracks") }.shouldBe("The binary BAM opens its native Genome editor", present, 2.minutes)
                    val canvas = driver.cast(tracks.component, NativeGenomeTrack::class)
                    val status = x { byAccessibleName("Genome query status") }
                    assertEquals(0, canvas.getRecordCount())
                    assertTrue(status.nativeDocumentText().contains("existing .bai or .csi BAM"))
                    textField { byAccessibleName("Genome locus") }.text = "chr1:10-12"
                    button { byVisibleText("Query locus") }.click()
                    status.shouldBe("The actual BAM index returns two overlapping reads", { nativeDocumentText().startsWith("chr1:10-12 · 2 records · BAM index overlap query") }, 1.minutes)
                    assertEquals(2, canvas.getRecordCount())
                    assertEquals("read1", canvas.getSelectedName())
                    assertTrue(x { byAccessibleName("Genome record details") }.nativeDocumentText().contains("CIGAR=4M; MAPQ=60; FLAGS=0; bases=CGTA"))
                }
            }
            val index = project.resolve("reads-csi.csi")
            Files.delete(index)
            ideFrame {
                button { byVisibleText("Query locus") }.click()
                x { byAccessibleName("Genome query status") }.shouldBe("The missing CSI is reported without rebuilding", { nativeDocumentText().contains("existing .bai or .csi BAM") }, 1.minutes)
                val canvas = driver.cast(x { byAccessibleName("Genome tracks") }.component, NativeGenomeTrack::class)
                assertEquals(2, canvas.getRecordCount())
                assertEquals("chr1:10-12", canvas.getLocusText())
            }
            for ((path, bytes) in original) {
                if (path == index) assertFalse(Files.exists(path)) else assertTrue(bytes.contentEquals(path.readBytes()))
            }
            assertFalse(Files.exists(project.resolve("reads-csi.bam.bai")))
            assertFalse(Files.exists(project.resolve("reads-csi.bam.csi")))
        }
        VmIde.assertNoConsentCrash()
        println("Ready: real BAI and alternate CSI BAM tracks displayed read spans and literal CIGAR details, preserved sources, and retained the last result after index deletion")
    }
    private fun resource(name: String): ByteArray = requireNotNull(javaClass.getResourceAsStream("/genome/bam/$name")).use { it.readBytes() }
}
