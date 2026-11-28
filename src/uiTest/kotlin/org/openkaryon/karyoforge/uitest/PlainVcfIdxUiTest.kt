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

class PlainVcfIdxUiTest {
    @Test
    fun existingLinearAndIntervalIndexesPreserveTextPreviewAndLastCompletedVariants() {
        val project = VmIde.project("plain VCF IDX")
        val original = mutableMapOf<Path, ByteArray>()
        for (kind in listOf("linear", "interval")) {
            for (name in listOf("$kind.vcf", "$kind.vcf.idx")) {
                val path = project.resolve(if (name == "interval.vcf.idx") "interval.idx" else name)
                val bytes = requireNotNull(javaClass.getResourceAsStream("/genome/idx/$name")).use { it.readBytes() }
                Files.write(path, bytes)
                original[path] = bytes
            }
            Files.setLastModifiedTime(project.resolve(indexName(kind)), Files.getLastModifiedTime(project.resolve("$kind.vcf")))
        }
        VmIde.context("plain-vcf-idx", project).runIdeWithDriver(runTimeout = 20.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            for (kind in listOf("linear", "interval")) {
                openOwnedFile(project.resolve("$kind.vcf"))
                ideFrame {
                    x { byVisibleText("Genome") }.shouldBe("Plain VCF has its explicit indexed editor", present, 2.minutes).click()
                    val canvas = driver.cast(x { byAccessibleName("Genome tracks") }.component, NativeGenomeTrack::class)
                    val status = x { byAccessibleName("Genome query status") }
                    assertEquals(0, canvas.getRecordCount())
                    assertTrue(status.nativeDocumentText().contains("existing .idx"))
                    textField { byAccessibleName("Genome locus") }.text = "chr1:10-12"
                    button { byVisibleText("Query locus") }.click()
                    status.shouldBe("Existing IDX returns actual overlapping variants", { nativeDocumentText().startsWith("chr1:10-12 · 2 record") }, 1.minutes)
                    assertTrue(status.nativeDocumentText().contains("VCF IDX $kind indexed chunk query"))
                    assertEquals(2, canvas.getRecordCount())
                    assertTrue(x { byAccessibleName("Genome record details") }.nativeDocumentText().contains("END=20;NOTE=literal%3Bvalue"))
                    x { byVisibleText("Preview") }.click()
                    x { byAccessibleName("Preview records") }.shouldBe("VCF preview remains available", present, 1.minutes)
                    x { byVisibleText("Text") }.shouldBe("The ordinary VCF Text editor remains available", present, 1.minutes).click()
                }
            }
            ideFrame {
                x { byVisibleText("Genome") }.click()
                Files.delete(project.resolve("interval.idx"))
                button { byVisibleText("Query locus") }.click()
                x { byAccessibleName("Genome query status") }.shouldBe("Missing IDX preserves the completed variants", { nativeDocumentText().contains("existing .idx") }, 1.minutes)
                val canvas = driver.cast(x { byAccessibleName("Genome tracks") }.component, NativeGenomeTrack::class)
                assertEquals(2, canvas.getRecordCount())
                assertEquals("chr1:10-12", canvas.getLocusText())
            }
            for ((path, bytes) in original) {
                if (path == project.resolve("interval.idx")) assertFalse(Files.exists(path))
                else assertTrue(bytes.contentEquals(path.readBytes()))
            }
            assertFalse(Files.exists(project.resolve("interval.vcf.idx")))
            assertFalse(Files.exists(project.resolve("interval.vcf.tbi")))
        }
        VmIde.assertNoConsentCrash()
        println("Ready: real linear and interval VCF IDX queries preserved Text and Preview, source bytes and completed variant ownership after index deletion")
    }
    private fun indexName(kind: String): String = if (kind == "interval") "interval.idx" else "linear.vcf.idx"
}
