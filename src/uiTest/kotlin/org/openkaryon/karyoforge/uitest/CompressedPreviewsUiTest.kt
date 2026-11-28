package org.openkaryon.karyoforge.uitest

import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.button
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.shouldBe
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.GZIPOutputStream
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.time.Duration.Companion.minutes

class CompressedPreviewsUiTest {
    @Test
    fun gzipAndBgzfKeepExactRecordPagesAndSavedCompressedBytes() {
        val project = VmIde.project("compressed previews")
        val csv = project.resolve("records.csv.gz")
        val bed = project.resolve("features.bed.bgz")
        val log = project.resolve("execution.log.gz")
        val csvBytes = gzip(("\ufeffid,value\r\n" + "01,\"λ\r\nliteral\"\r\n".repeat(201)).toByteArray())
        val bedBytes = bgzf(("track name=owned\n" + "chr1\t0\t9\tinterval\n".repeat(201)).toByteArray())
        val logBytes = gzip("saved compressed log\n".toByteArray())
        csv.writeBytes(csvBytes); bed.writeBytes(bedBytes); log.writeBytes(logBytes)
        VmIde.context("compressed-previews", project).runIdeWithDriver(runTimeout = 15.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            openOwnedFile(csv)
            ideFrame {
                x { contains(byVisibleText("CSV records 1–200")) }.shouldBe("Gzip opens its first record page", present, 2.minutes)
                x { contains(byVisibleText("Gzip sequential decompression")) }.shouldBe("Sequential gzip access is identified", present, 1.minutes)
                val details = x { byAccessibleName("Preview record details") }
                assertTrue(details.nativeDocumentText().contains("Decoded byte"))
                assertTrue(details.nativeDocumentText().contains("id: 01"))
                assertTrue(details.nativeDocumentText().contains("literal"))
                button { byVisibleText("Next page") }.click()
                x { contains(byVisibleText("CSV records 201–201")) }.shouldBe("Gzip replays to the exact next record", present, 1.minutes)
                assertTrue(details.nativeDocumentText().contains("id: 01"))
                button { byVisibleText("Previous page") }.click()
                x { contains(byVisibleText("CSV records 1–200")) }.shouldBe("Previous restores the saved header", present, 1.minutes)
            }
            openOwnedFile(bed)
            ideFrame {
                x { contains(byVisibleText("BED records 1–200")) }.shouldBe("BGZF opens a native annotation preview", present, 2.minutes)
                x { contains(byVisibleText("BGZF block seek")) }.shouldBe("Block seek access is identified", present, 1.minutes)
                val details = x { byAccessibleName("Preview record details") }
                assertTrue(details.nativeDocumentText().contains("chromStart: 0\nchromEnd: 9"))
                button { byVisibleText("Next page") }.click()
                x { contains(byVisibleText("BED records 201–201")) }.shouldBe("BGZF seeks to the final record", present, 1.minutes)
                button { byVisibleText("Previous page") }.click()
                x { contains(byVisibleText("BED records 1–200")) }.shouldBe("BGZF Previous restores the first page", present, 1.minutes)
                button { byVisibleText("Metadata / headers") }.click()
                assertTrue(x { byAccessibleName("Preview metadata") }.nativeDocumentText().contains("track name=owned"))
            }
            openOwnedFile(log)
            ideFrame {
                x { contains(byVisibleText("LOG records 1–1")) }.shouldBe("Compressed log records open without Tail", present, 2.minutes)
                assertTrue(x { byAccessibleName("Preview record details") }.nativeDocumentText().contains("saved compressed log"))
            }
        }
        assertArrayEquals(csvBytes, csv.readBytes()); assertArrayEquals(bedBytes, bed.readBytes()); assertArrayEquals(logBytes, log.readBytes())
        VmIde.assertNoConsentCrash()
        println("Ready: gzip replay and BGZF virtual seeking preserved native record pages and compressed source bytes")
    }

    private fun gzip(source: ByteArray): ByteArray = ByteArrayOutputStream().also { out ->
        GZIPOutputStream(out).use { it.write(source) }
    }.toByteArray()

    private fun bgzf(source: ByteArray): ByteArray = ByteArrayOutputStream().also { out ->
        source.asList().chunked(1024).forEach { out.write(block(it.toByteArray())) }
        out.write(block(byteArrayOf()))
    }.toByteArray()

    private fun block(source: ByteArray): ByteArray {
        val deflater = Deflater(6, true)
        val packed = ByteArrayOutputStream()
        try {
            deflater.setInput(source); deflater.finish()
            val buffer = ByteArray(4096)
            while (!deflater.finished()) { val n = deflater.deflate(buffer); packed.write(buffer, 0, n) }
        } finally { deflater.end() }
        val bytes = ByteArray(18 + packed.size() + 8)
        fun number(offset: Int, value: Long, width: Int) { repeat(width) { bytes[offset + it] = (value ushr (8 * it)).toByte() } }
        bytes[0] = 31; bytes[1] = 139.toByte(); bytes[2] = 8; bytes[3] = 4; bytes[9] = 255.toByte()
        bytes[10] = 6; bytes[12] = 'B'.code.toByte(); bytes[13] = 'C'.code.toByte(); bytes[14] = 2
        number(16, bytes.size.toLong() - 1, 2); packed.toByteArray().copyInto(bytes, 18)
        val crc = CRC32().also { it.update(source) }
        number(bytes.size - 8, crc.value, 4); number(bytes.size - 4, source.size.toLong(), 4)
        return bytes
    }
}
