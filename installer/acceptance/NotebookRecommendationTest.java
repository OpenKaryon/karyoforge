package org.openkaryon.karyoforge.qa;

import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.EditorNotificationPanel;
import org.openkaryon.karyoforge.notebook.editor.NotebookEditorProvider;
import org.openkaryon.karyoforge.notebook.editor.NotebookFileEditor;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Exercise the actual packaged callback with a deterministic suggestion in this test plugin only. */
public final class NotebookRecommendationTest extends BasePlatformTestCase {
    private static final String PREFIX = "com.intellij.openapi.updateSettings.impl.pluginsAdvertisement.";
    private static final String INPUT = """
            {"nbformat":4,"nbformat_minor":5,"metadata":{},"cells":[]}
            """;
    private VirtualFile file;
    private FileEditor editor;
    private Method callback;
    private Object suggestion;
    private EditorNotificationPanel panel;
    private final AtomicInteger calls = new AtomicInteger();

    @Override protected void setUp() throws Exception {
        super.setUp();
        var provider = Class.forName(PREFIX + "PluginAdvertiserEditorNotificationProvider");
        var type = Class.forName(PREFIX + "PluginSuggestion");
        var fallback = Class.forName(provider.getName() + "$AdvertiserSuggestion");
        callback = provider.getDeclaredMethod("collectNotificationData$lambda$3", type, Project.class, fallback, FileEditor.class);
        callback.setAccessible(true);
        panel = new EditorNotificationPanel();
        suggestion = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) ->
                switch (method.getName()) {
                    case "getPluginIds" -> List.of();
                    case "apply" -> { calls.incrementAndGet(); yield panel; }
                    case "toString" -> "Test recommendation";
                    default -> throw new AssertionError(method);
                });
        file = myFixture.addFileToProject("review.ipynb", INPUT).getVirtualFile();
        editor = new NotebookEditorProvider().createEditor(getProject(), file);
        Disposer.register(getTestRootDisposable(), editor);
        assertTrue(editor instanceof NotebookFileEditor);
    }

    private Object render(FileEditor target) throws Exception {
        return callback.invoke(null, suggestion, getProject(), null, target);
    }

    public void testSkipOnlyTheOwnedNotebook() throws Exception {
        assertNull(render(editor));
        assertEquals(0, calls.get());
    }

    public void testEmbeddedTextEditorStillReceivesRecommendations() throws Exception {
        assertSame(panel, render(((NotebookFileEditor) editor).getTextEditor()));
        assertEquals(1, calls.get());
    }

    public void testAnotherEditorWithTheSameNameStillReceivesRecommendations() throws Exception {
        var other = (FileEditor) Proxy.newProxyInstance(FileEditor.class.getClassLoader(),
                new Class<?>[]{FileEditor.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> editor.getName();
                    case "isValid" -> true;
                    case "isModified" -> false;
                    case "toString" -> "Another editor";
                    default -> throw new AssertionError(method);
                });
        assertSame(panel, render(other));
        assertEquals(1, calls.get());
    }

    public void testRepeatLeavesContentSdkAndAssociationsIntact() throws Exception {
        var roots = ProjectRootManager.getInstance(getProject());
        var sdk = roots.getProjectSdk();
        var types = FileTypeManager.getInstance();
        var json = file.getFileType();
        var associations = List.copyOf(types.getAssociations(json));
        for (int i = 0; i < 3; i++) assertNull(render(editor));
        assertEquals(INPUT, com.intellij.openapi.vfs.VfsUtilCore.loadText(file));
        assertFalse(editor.isModified());
        assertSame(sdk, roots.getProjectSdk());
        assertSame(json, file.getFileType());
        assertEquals(associations, types.getAssociations(json));
    }
}
