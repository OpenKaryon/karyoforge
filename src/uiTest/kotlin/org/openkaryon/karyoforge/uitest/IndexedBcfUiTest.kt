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

class IndexedBcfUiTest {
    @Test
    fun actualBcfCsiPreservesNullableGenotypesCohortOrderAndLastCompletedTracks() {
        val project = VmIde.project("indexed BCF tracks")
        val original = mutableMapOf<Path, ByteArray>()
        for (name in listOf("variants", "aliases", "cohort", "sparse")) {
            val source = project.resolve("$name.bcf")
            val index = project.resolve(if (name == "aliases") "aliases.csi" else "$name.bcf.csi")
            Files.write(source, resource("$name.bcf"))
            Files.write(index, resource("$name.bcf.csi"))
            Files.setLastModifiedTime(index, Files.getLastModifiedTime(source))
            original[source] = source.readBytes()
            original[index] = index.readBytes()
        }
        VmIde.context("indexed-bcf", project).runIdeWithDriver(runTimeout = 20.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            for ((name, locus, selected) in listOf(
                Triple("variants", "chr1:205-205", "multi"),
                Triple("aliases", "chr1:500-500", "KF_PREVIEW_AD"),
                Triple("cohort", "chr1:300-300", "cohort"),
                Triple("sparse", "chr2:10-10", "sparse-second")
            )) {
                openOwnedFile(project.resolve("$name.bcf"))
                ideFrame {
                    val tracks = x { byAccessibleName("Genome tracks") }.shouldBe("BCF opens the native Genome editor", present, 2.minutes)
                    val canvas = driver.cast(tracks.component, NativeGenomeTrack::class)
                    val status = x { byAccessibleName("Genome query status") }
                    assertEquals(0, canvas.getRecordCount())
                    assertTrue(status.nativeDocumentText().contains("existing .csi"))
                    textField { byAccessibleName("Genome locus") }.text = locus
                    button { byVisibleText("Query locus") }.click()
                    status.shouldBe("Existing CSI returns the actual BCF record", { nativeDocumentText().startsWith("$locus · 1 record") }, 1.minutes)
                    assertTrue(status.nativeDocumentText().contains("BCF 2.2 CSI indexed chunk query"))
                    assertEquals(selected, canvas.getSelectedName())
                    val detail = x { byAccessibleName("Genome record details") }.nativeDocumentText()
                    if (name == "variants" || name == "aliases") assertTrue(detail.contains("9,.,1"))
                    if (name == "aliases") assertTrue(detail.contains("NOTE=KF_PREVIEW_AD"))
                    if (name == "cohort") {
                        assertTrue(status.nativeDocumentText().contains("Samples: 40; preview columns in header order:"))
                        assertTrue(detail.contains("0|."))
                        assertTrue(detail.contains(".|1"))
                    }
                }
            }
            Files.delete(project.resolve("sparse.bcf.csi"))
            ideFrame {
                button { byVisibleText("Query locus") }.click()
                x { byAccessibleName("Genome query status") }.shouldBe("A missing CSI preserves the completed track", { nativeDocumentText().contains("existing .csi") }, 1.minutes)
                val canvas = driver.cast(x { byAccessibleName("Genome tracks") }.component, NativeGenomeTrack::class)
                assertEquals(1, canvas.getRecordCount())
                assertEquals("chr2:10-10", canvas.getLocusText())
                assertEquals("sparse-second", canvas.getSelectedName())
            }
            for ((path, bytes) in original) {
                if (path == project.resolve("sparse.bcf.csi")) assertFalse(Files.exists(path)) else assertTrue(bytes.contentEquals(path.readBytes()))
            }
            assertFalse(Files.exists(project.resolve("aliases.bcf.csi")))
            assertFalse(Files.exists(project.resolve("sparse.csi")))
        }
        VmIde.assertNoConsentCrash()
        println("Ready: real BCF 2.2 CSI queries retained partial AD/PL, phase, source metadata names, first32 cohort columns, sparse contig indexes and the completed track after index deletion")
    }
    private fun resource(name: String): ByteArray = requireNotNull(javaClass.getResourceAsStream("/genome/bcf/$name")).use { it.readBytes() }
}
