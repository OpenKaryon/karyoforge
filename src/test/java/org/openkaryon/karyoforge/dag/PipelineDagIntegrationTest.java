package org.openkaryon.karyoforge.dag;

import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.ui.UIUtil;

import java.nio.file.Files;
import java.util.concurrent.TimeUnit;

public final class PipelineDagIntegrationTest extends BasePlatformTestCase {
    public void testOpeningADotFilePopulatesTheNativeToolWindow() throws Exception {
        String id = "KaryoForge DAG";
        var manager = ToolWindowManager.getInstance(getProject());
        assertNotNull(ActionManager.getInstance().getAction("org.openkaryon.karyoforge.dag.open"));
        assertNull(manager.getToolWindow(id));
        var path = Files.createTempFile("pipeline-dag-", ".dot");
        try {
            Files.writeString(path, "digraph { input -> output; }");
            var file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path);
            assertNotNull(file);
            OpenPipelineDagAction.open(getProject(), file);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (manager.getToolWindow(id) == null && System.nanoTime() < deadline) {
                UIUtil.dispatchAllInvocationEvents();
                Thread.sleep(10);
            }
            var window = manager.getToolWindow(id);
            assertNotNull("Opening a valid export registers the DAG tool window", window);
            var content = window.getContentManager().getContent(0);
            assertNotNull(content);
            assertEquals(file.getName(), content.getDisplayName());
        } finally {
            if (manager.getToolWindow(id) != null) manager.unregisterToolWindow(id);
            Files.deleteIfExists(path);
        }
    }
}
