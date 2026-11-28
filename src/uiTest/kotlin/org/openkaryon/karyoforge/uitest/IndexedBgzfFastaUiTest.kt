package org.openkaryon.karyoforge.uitest

import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.button
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.shouldBe
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

class IndexedBgzfFastaUiTest {
    @Test
    fun bgzfLocusCrossesIndexedBlocksAndRejectsAStaleGziWithoutChangingSource() {
        val project = VmIde.project("indexed BGZF FASTA")
        val source = project.resolve("indexed.fa.bgz")
        val fai = project.resolve("indexed.fa.bgz.fai")
        val gzi = project.resolve("indexed.fa.bgz.gzi")
        val sequence = "acgt".repeat(30_000)
        val decoded = ">chr1\n$sequence\n".toByteArray(Charsets.US_ASCII)
        val compressed = ByteArrayOutputStream()
        val offsets = mutableListOf<Pair<Long, Long>>()
        for (start in decoded.indices step 60_000) {
            if (start > 0) offsets.add(compressed.size().toLong() to start.toLong())
            compressed.write(block(decoded.copyOfRange(start, minOf(decoded.size, start + 60_000))))
        }
        compressed.write(block(byteArrayOf()))
        val original = compressed.toByteArray()
        val index = ByteBuffer.allocate(8 + offsets.size * 16).order(ByteOrder.LITTLE_ENDIAN).putLong(offsets.size.toLong())
        offsets.forEach { (raw, logical) -> index.putLong(raw).putLong(logical) }
        source.writeBytes(original)
        fai.writeText("chr1\t120000\t6\t120000\t120001\n")
        gzi.writeBytes(index.array())
        for (path in listOf(fai, gzi)) Files.setLastModifiedTime(path, Files.getLastModifiedTime(source))
        VmIde.context("indexed-bgzf-fasta", project).runIdeWithDriver(runTimeout = 20.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            openOwnedFile(source)
            ideFrame {
                x { byVisibleText("Genome") }.shouldBe("BGZF FASTA offers indexed tracks", present, 2.minutes).click()
                val canvas = driver.cast(x { byAccessibleName("Genome tracks") }.component, NativeGenomeTrack::class)
                val status = x { byAccessibleName("Genome query status") }
                val details = x { byAccessibleName("Genome record details") }
                assertEquals(0, canvas.getRecordCount())
                textField { byAccessibleName("Genome locus") }.text = "chr1:59990-60021"
                button { byVisibleText("Query locus") }.click()
                status.shouldBe("The locus crosses its indexed BGZF boundary", { nativeDocumentText().startsWith("chr1:59990-60021 · 1 record") }, 1.minutes)
                assertTrue(status.nativeDocumentText().contains("FAI/GZI block lookup"))
                assertTrue(details.nativeDocumentText().contains(sequence.substring(59_989, 60_021).uppercase()))
                assertEquals("chr1:59990-60021", canvas.getLocusText())
                button { byVisibleText("Zoom in") }.click()
                status.shouldBe("Indexed compressed zoom in completes", { nativeDocumentText().startsWith("chr1:59998-60013 · 1 record") }, 1.minutes)
                button { byVisibleText("Zoom out") }.click()
                status.shouldBe("Indexed compressed zoom out completes", { nativeDocumentText().startsWith("chr1:59990-60021 · 1 record") }, 1.minutes)
                Files.setLastModifiedTime(gzi, FileTime.fromMillis(Files.getLastModifiedTime(source).toMillis() - 10_000))
                button { byVisibleText("Query locus") }.click()
                status.shouldBe("A stale GZI is rejected", { nativeDocumentText().contains("GZI index is older") }, 1.minutes)
                assertEquals("chr1:59990-60021", canvas.getLocusText())
                assertTrue(details.nativeDocumentText().contains(sequence.substring(59_989, 60_021).uppercase()))
                x { byVisibleText("Preview") }.click()
                x { contains(byVisibleText("FASTA records 1–1")) }.shouldBe("Compressed record preview remains independent of GZI", present, 1.minutes)
            }
            assertTrue(original.contentEquals(source.readBytes()))
            assertTrue(index.array().contentEquals(gzi.readBytes()))
        }
        VmIde.assertNoConsentCrash()
        println("Ready: indexed BGZF FASTA crossed blocks, zoomed and retained tracks on stale GZI while preserving compressed preview and source bytes")
    }
    private fun block(text: ByteArray): ByteArray {
        val deflater = Deflater(6, true)
        val encoded = ByteArray(65_536)
        val count = try {
            deflater.setInput(text); deflater.finish()
            deflater.deflate(encoded).also { check(deflater.finished()) }
        } finally { deflater.end() }
        val bytes = ByteBuffer.allocate(18 + count + 8).order(ByteOrder.LITTLE_ENDIAN)
        bytes.put(byteArrayOf(31, 139.toByte(), 8, 4, 0, 0, 0, 0, 0, 255.toByte(), 6, 0, 66, 67, 2, 0))
        bytes.putShort((bytes.capacity() - 1).toShort()).put(encoded, 0, count)
        val crc = CRC32().apply { update(text) }
        bytes.putInt(crc.value.toInt()).putInt(text.size)
        return bytes.array()
    }
}
