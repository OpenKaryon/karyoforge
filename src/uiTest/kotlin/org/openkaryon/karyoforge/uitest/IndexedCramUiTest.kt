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

class IndexedCramUiTest {
    @Test
    fun explicitPlainAndBgzfReferencesOwnReadOnlyCramTracksAcrossReferenceAndIndexFailures() {
        val project = VmIde.project("indexed CRAM tracks")
        val original = mutableMapOf<Path, ByteArray>()
        val sources = mutableMapOf<String, Path>()
        val references = mutableMapOf<String, Path>()
        fun write(path: Path, bytes: ByteArray): Path {
            Files.write(path, bytes); original[path] = bytes; return path
        }
        for (kind in listOf("plain", "bgzf")) {
            val source = write(project.resolve("reads-$kind.cram"), resource("alignment.cram"))
            val index = write(project.resolve(if (kind == "plain") "reads-plain.cram.crai" else "reads-bgzf.crai"), resource("alignment.cram.crai"))
            Files.setLastModifiedTime(index, Files.getLastModifiedTime(source)); sources[kind] = source
            val name = if (kind == "plain") "reference.fa" else "reference.fa.bgz"
            val reference = write(project.resolve(name), resource(name)); references[kind] = reference
            for (suffix in if (kind == "plain") listOf(".fai") else listOf(".fai", ".gzi")) {
                val refIndex = write(Path.of(reference.toString() + suffix), resource(name + suffix))
                Files.setLastModifiedTime(refIndex, Files.getLastModifiedTime(reference))
            }
        }
        val incorrect = resource("reference.fa")
        val headerEnd = incorrect.indexOf('\n'.code.toByte()) + 1
        for (i in headerEnd until incorrect.size) if (incorrect[i] != '\n'.code.toByte() && incorrect[i] != '\r'.code.toByte()) incorrect[i] = 'A'.code.toByte()
        val wrong = write(project.resolve("incorrect-reference.fa"), incorrect)
        val wrongIndex = write(Path.of(wrong.toString() + ".fai"), resource("reference.fa.fai"))
        Files.setLastModifiedTime(wrongIndex, Files.getLastModifiedTime(wrong))
        VmIde.context("indexed-cram", project).runIdeWithDriver(runTimeout = 20.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            for (kind in listOf("plain", "bgzf")) {
                openOwnedFile(sources.getValue(kind))
                ideFrame {
                    val canvas = driver.cast(x { byAccessibleName("Genome tracks") }.shouldBe("The CRAM opens its native Genome editor", present, 2.minutes).component, NativeGenomeTrack::class)
                    val status = x { byAccessibleName("Genome query status") }
                    assertEquals(0, canvas.getRecordCount())
                    textField { byAccessibleName("Genome locus") }.text = "chr1:10-12"
                    status.shouldBe("CRAM requests an explicit local reference", { nativeDocumentText().contains("explicitly selected local FASTA") }, 1.minutes)
                    textField { byAccessibleName("CRAM FASTA reference") }.text = references.getValue(kind).toString()
                    assertEquals(0, canvas.getRecordCount())
                    button { byAccessibleName("Query locus") }.click()
                    status.shouldBe("The actual CRAI and selected reference return two reads", { nativeDocumentText().startsWith("chr1:10-12 · 2 records · CRAI indexed overlap query") }, 1.minutes)
                    assertEquals(2, canvas.getRecordCount()); assertEquals("read1", canvas.getSelectedName())
                    assertTrue(status.nativeDocumentText().contains("Last completed reference: " + references.getValue(kind)))
                    assertTrue(x { byAccessibleName("Genome record details") }.nativeDocumentText().contains("CIGAR=4M; MAPQ=60; FLAGS=0; bases=CGTA"))
                    textField { byAccessibleName("CRAM FASTA reference") }.text = wrong.toString()
                    assertEquals(2, canvas.getRecordCount())
                    assertTrue(status.nativeDocumentText().contains("Last completed reference: " + references.getValue(kind)))
                    button { byAccessibleName("Query locus") }.click()
                    status.shouldBe("An incorrect reference is rejected by MD5 without replacing the track", { nativeDocumentText().contains("md5", ignoreCase = true) }, 1.minutes)
                    assertEquals(2, canvas.getRecordCount()); assertEquals("chr1:10-12", canvas.getLocusText())
                    assertTrue(status.nativeDocumentText().contains("Last completed reference: " + references.getValue(kind)))
                }
            }
            val index = project.resolve("reads-bgzf.crai"); Files.delete(index)
            ideFrame {
                textField { byAccessibleName("CRAM FASTA reference") }.text = references.getValue("bgzf").toString()
                button { byAccessibleName("Query locus") }.click()
                val status = x { byAccessibleName("Genome query status") }
                status.shouldBe("The missing CRAI keeps the completed reference and track", { nativeDocumentText().contains("existing .crai") }, 1.minutes)
                val canvas = driver.cast(x { byAccessibleName("Genome tracks") }.component, NativeGenomeTrack::class)
                assertEquals(2, canvas.getRecordCount()); assertEquals("chr1:10-12", canvas.getLocusText())
                assertTrue(status.nativeDocumentText().contains("Last completed reference: " + references.getValue("bgzf")))
            }
            for ((path, bytes) in original) {
                if (path == index) assertFalse(Files.exists(path)) else assertTrue(bytes.contentEquals(path.readBytes()))
            }
            assertFalse(Files.exists(project.resolve("reads-bgzf.cram.crai")))
        }
        VmIde.assertNoConsentCrash()
        println("Ready: explicit plain and BGZF references decoded native CRAM tracks, rejected MD5 and CRAI failures with correct last-reference ownership, and preserved sources and indexes")
    }
    private fun resource(name: String): ByteArray = requireNotNull(javaClass.getResourceAsStream("/genome/cram/$name")).use { it.readBytes() }
}
