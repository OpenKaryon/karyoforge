package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.button
import com.intellij.driver.sdk.ui.components.elements.checkBox
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.shouldBe
import com.intellij.driver.sdk.ui.ui
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import kotlin.io.path.writeBytes
import kotlin.time.Duration.Companion.minutes

/** Common data controls retain their real readers and explicit index queries in every role. */
class UsageDataViewsUiTest {
    private val roles = listOf("General editing", "Software Development", "Science & data", "ML & AI")

    private fun Driver.choose(role: String) {
        invokeAction("org.openkaryon.karyoforge.usage.change", now = false)
        awaitCondition("The role transaction opens", 1.minutes) { ui.dialog({ byTitle("Presets & Modules - KaryoForge") }).present() }
        ui.dialog({ byTitle("Presets & Modules - KaryoForge") }) {
            for (name in roles) {
                val choice = checkBox { byAccessibleName("Role $name") }
                if (name == role) choice.check() else choice.uncheck()
            }
            button { byVisibleText("Next") }.click()
            for (name in listOf("Bioinformatics", "Databases", "Remote / HPC", "Containers / execution targets")) {
                assertFalse(driver.cast(checkBox { byAccessibleName("Module $name") }.component, SetupToggleState::class).isSelected(),
                    "Viewing a common file must not select $name")
            }
            for (name in listOf("Python", "R", "Nextflow")) {
                assertFalse(driver.cast(checkBox { byAccessibleName("Language $name") }.component, SetupToggleState::class).isSelected())
            }
            button { byVisibleText("Next") }.click(); button { byVisibleText("Finish") }.click()
        }
        awaitCondition("The selected role applies", 1.minutes) { !ui.dialog({ byTitle("Presets & Modules - KaryoForge") }).present() }
    }

    private var opened = false

    private fun Driver.fresh(file: Path) {
        if (opened) invokeAction("CloseAllEditors", now = true)
        openOwnedFile(file)
        opened = true
    }

    private fun digest(file: Path): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(file).use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
        }
        return digest.digest()
    }

    private fun resource(name: String): ByteArray = requireNotNull(javaClass.getResourceAsStream("/genome/tabix/$name")).use { it.readBytes() }

    @Test fun allRolesKeepLargeAndCompressedPreviewsAndIndexedQueriesWithoutSelectingModules() {
        val project = VmIde.project("common data roles")
        Files.delete(project.resolve("main.py"))
        val csv = project.resolve("records.csv.gz")
        GZIPOutputStream(Files.newOutputStream(csv)).use { output ->
            output.write(("\ufeffid,value\r\n" + "0001,\"λ\r\nliteral\"\r\n".repeat(201)).toByteArray(Charsets.UTF_8))
        }
        val plain = project.resolve("large.fa")
        val compressed = project.resolve("large.fa.gz")
        val bases = 65_537L * 1024
        val line = ("ACGT".repeat(256) + "\n").toByteArray(Charsets.US_ASCII)
        Files.newOutputStream(plain).use { raw ->
            GZIPOutputStream(Files.newOutputStream(compressed)).use { packed ->
                val header = ">owned streamed sequence\n".toByteArray(Charsets.US_ASCII)
                raw.write(header); packed.write(header)
                repeat(65_537) { raw.write(line); packed.write(line) }
            }
        }
        assertTrue(Files.size(plain) > 64L * 1024 * 1024)
        val bed = project.resolve("indexed.bed.bgz").also { it.writeBytes(resource("intervals-tbi.bed.bgz")) }
        val index = project.resolve("indexed.bed.bgz.tbi").also { it.writeBytes(resource("intervals-tbi.bed.bgz.tbi")) }
        Files.setLastModifiedTime(index, Files.getLastModifiedTime(bed))
        val expected = listOf(csv, plain, compressed, bed, index).associateWith(::digest)
        val context = VmIde.context("usage-data-views", project); VmIde.usage(context)
        context.runIdeWithDriver(runTimeout = 35.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            for (role in roles) {
                choose(role)
                fresh(csv)
                ideFrame {
                    x { contains(byVisibleText("CSV records 1–200")) }.shouldBe("Compressed CSV opens in $role", present, 2.minutes)
                    val details = x { byAccessibleName("Preview record details") }
                    assertTrue(details.nativeDocumentText().contains("id: 0001"))
                    assertTrue(details.nativeDocumentText().replace("\r\n", "\n").contains("λ\nliteral"))
                    button { byVisibleText("Next page") }.click()
                    x { contains(byVisibleText("CSV records 201–201")) }.shouldBe("Exact gzip paging remains available in $role", present, 1.minutes)
                    assertTrue(details.nativeDocumentText().contains("id: 0001"))
                    button { byVisibleText("Previous page") }.click()
                    x { contains(byVisibleText("CSV records 1–200")) }.shouldBe("Previous restores the gzip page in $role", present, 1.minutes)
                }
                for (source in listOf(plain, compressed)) {
                    fresh(source)
                    ideFrame {
                        x { contains(byVisibleText("FASTA records 1–1")) }.shouldBe("A complete large FASTA record streams in $role", present, 3.minutes)
                        val details = x { byAccessibleName("Preview record details") }.nativeDocumentText()
                        assertTrue(details.contains("Length: $bases"), details.take(300))
                        assertTrue(details.contains("GC %: 50.00"), details.take(300))
                        assertTrue(details.contains("ACGT".repeat(256)))
                        assertTrue(details.length <= 32 * 1024, "Retained details stay bounded for the large record")
                    }
                }
                fresh(bed)
                ideFrame {
                    x { byVisibleText("Genome") }.shouldBe("Explicit indexed inspection remains available in $role", present, 2.minutes).click()
                    val canvas = driver.cast(x { byAccessibleName("Genome tracks") }.component, NativeGenomeTrack::class)
                    assertEquals(0, canvas.getRecordCount(), "A fresh editor does not run its genomic query automatically")
                    textField { byAccessibleName("Genome locus") }.text = "chr1:10-12"
                    button { byVisibleText("Query locus") }.click()
                    x { byAccessibleName("Genome query status") }.shouldBe("The existing TBI query completes in $role", {
                        nativeDocumentText().startsWith("chr1:10-12 · 2 record")
                    }, 1.minutes)
                    assertEquals(2, canvas.getRecordCount())
                    assertEquals("chr1:10-12", canvas.getLocusText())
                    assertTrue(x { byAccessibleName("Genome record details") }.nativeDocumentText()
                        .contains(String(resource("intervals-tbi.bed.bgz.expected.txt"), Charsets.UTF_8).lineSequence().first()))
                    x { byVisibleText("Preview") }.click()
                    x { byAccessibleName("Preview records") }.shouldBe("The BGZF record preview remains available in $role", present, 1.minutes)
                }
                for ((file, bytes) in expected) assertArrayEquals(bytes, digest(file), "Browsing must preserve ${file.fileName}")
            }
            choose(roles.last()) // Assert that the final file operations did not silently select a module or language.
            invokeAction("CloseAllEditors", now = true)
        }
        for ((file, bytes) in expected) assertArrayEquals(bytes, digest(file))
        assertFalse(Files.exists(project.resolve("large.fa.fai")))
        assertFalse(Files.exists(project.resolve("large.fa.gz.fai")))
        assertFalse(Files.exists(project.resolve("indexed.bed.bgz.csi")))
        VmIde.assertNoConsentCrash()
    }
}
