package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.Remote
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.common.toolwindows.projectView
import com.intellij.driver.sdk.ui.present
import com.intellij.driver.sdk.ui.shouldBe
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import kotlin.io.path.readBytes
import kotlin.time.Duration.Companion.minutes

class BiologyFileIconsUiTest {
    @Test
    fun projectTreeRendersNativeFormatIconsWithoutOpeningSourceEditors() {
        val project = VmIde.project("native biology icons")
        val sources = mapOf(
            "reference.fa" to ">chr1\nACGT\n".toByteArray(), "reads.fq" to "@read\nA\n+\n!\n".toByteArray(),
            "variants.vcf" to "##fileformat=VCFv4.3\n".toByteArray(), "genes.gff3" to "##gff-version 3\n".toByteArray(),
            "intervals.bed" to "chr1\t0\t4\n".toByteArray(),
            "alignment.bam" to resource("/genome/bam/alignment.bam"),
            "alignment.cram" to resource("/genome/cram/alignment.cram"),
            "variants.bcf" to resource("/genome/icon-fixtures/variants.bcf"),
            "reference.fa.bgz" to resource("/genome/cram/reference.fa.bgz"),
            "matrix.h5ad" to byteArrayOf(137.toByte(), 72, 68, 70, 13, 10, 26, 10)
        )
        sources.forEach { (name, source) -> Files.write(project.resolve(name), source) }
        val descriptions = mapOf(
            "reference.fa" to "FASTA sequences", "reference.fa.bgz" to "FASTA sequences",
            "reads.fq" to "FASTQ reads", "variants.vcf" to "VCF / BCF variants", "variants.bcf" to "VCF / BCF variants",
            "genes.gff3" to "GFF / GTF annotations", "intervals.bed" to "BED intervals",
            "alignment.bam" to "BAM alignments", "alignment.cram" to "CRAM alignments", "matrix.h5ad" to "H5AD matrix"
        )
        VmIde.context("biology-file-icons", project).runIdeWithDriver(runTimeout = 20.minutes).useDriverAndCloseIde {
            waitForPythonIndexing(10.minutes)
            ideFrame {
                val component = projectView().projectViewTree.shouldBe("The project file tree is visible", present, 2.minutes)
                val tree = driver.cast(component.component, FormatIconTree::class)
                driver.withContext(OnDispatcher.EDT) { tree.expandRow(0) }
                component.shouldBe("Each supported format has its native tree icon", {
                    driver.withContext(OnDispatcher.EDT) {
                        val tooltips = mutableMapOf<String, String>()
                        val tooltipType = utility(IconRuntimeClass::class).forName("com.intellij.ui.icons.IconWithToolTip")
                        val renderer = tree.getCellRenderer()
                        val model = tree.getModel()
                        for (row in 0 until minOf(tree.getRowCount(), 100)) {
                            val node = tree.getPathForRow(row)?.getLastPathComponent() ?: continue
                            val cell = renderer.getTreeCellRendererComponent(tree, node, false, tree.isExpanded(row), model.isLeaf(node), row, false)
                            val icon = cell.getIcon() ?: continue
                            if (tooltipType.isInstance(icon)) {
                                val name = cell.getAccessibleContext().getAccessibleName()
                                cast(icon, FormatTooltipIcon::class).getToolTip(false)?.let { tooltips[name] = it }
                            }
                        }
                        descriptions.all { (name, description) -> tooltips[name] == description }
                    }
                }, 2.minutes)
            }
            sources.forEach { (name, source) -> assertTrue(source.contentEquals(project.resolve(name).readBytes())) }
            assertEquals(0L, Files.list(project).use { files -> files.filter { it.toString().endsWith(".fai") || it.toString().endsWith(".gzi") }.count() })
        }
        VmIde.assertNoConsentCrash()
        println("Ready: each actual binary BAM CRAM BCF and HDF5 signature file and each text format displayed its own native project-tree icon without source changes or implicit indexes")
    }
    private fun resource(name: String): ByteArray = requireNotNull(javaClass.getResourceAsStream(name)).use { it.readBytes() }
}

@Remote("javax.swing.JTree")
private interface FormatIconTree {
    fun expandRow(row: Int)
    fun getRowCount(): Int
    fun isExpanded(row: Int): Boolean
    fun getPathForRow(row: Int): FormatIconTreePath?
    fun getCellRenderer(): FormatIconTreeRenderer
    fun getModel(): FormatIconTreeModel
}
@Remote("javax.swing.tree.TreePath")
private interface FormatIconTreePath { fun getLastPathComponent(): FormatTreeNode }
@Remote("java.lang.Object")
private interface FormatTreeNode
@Remote("javax.swing.tree.TreeModel")
private interface FormatIconTreeModel { fun isLeaf(node: FormatTreeNode): Boolean }
@Remote("javax.swing.tree.TreeCellRenderer")
private interface FormatIconTreeRenderer {
    fun getTreeCellRendererComponent(tree: FormatIconTree, node: FormatTreeNode, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, focus: Boolean): FormatIconCell
}
@Remote("com.intellij.ui.SimpleColoredComponent")
private interface FormatIconCell {
    fun getIcon(): FormatRendererIcon?
    fun getAccessibleContext(): FormatRendererAccessibility
}
@Remote("javax.accessibility.AccessibleContext")
private interface FormatRendererAccessibility { fun getAccessibleName(): String }
@Remote("javax.swing.Icon")
private interface FormatRendererIcon
@Remote("java.lang.Class")
private interface IconRuntimeClass {
    fun forName(name: String): IconRuntimeClass
    fun isInstance(icon: FormatRendererIcon): Boolean
}
@Remote("com.intellij.ui.icons.IconWithToolTip")
private interface FormatTooltipIcon { fun getToolTip(composite: Boolean): String? }
