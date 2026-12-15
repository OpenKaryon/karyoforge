package org.openkaryon.karyoforge.languages.markdown;

import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.TextEditor;
import com.intellij.openapi.fileEditor.TextEditorWithPreview;
import com.intellij.openapi.fileEditor.ex.FileEditorProviderManager;
import com.intellij.openapi.fileEditor.FileEditorProvider;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.intellij.plugins.markdown.settings.MarkdownSettings;
import org.intellij.plugins.markdown.ui.preview.MarkdownSplitEditorProvider;
import org.intellij.plugins.markdown.ui.preview.MarkdownHtmlPanel;
import org.intellij.plugins.markdown.ui.preview.MarkdownHtmlPanelProvider;

/** The production provider list is essential: the unit-test FileEditorManager
 * substitutes TextEditor even when production selected a browser-only provider.
 */
public final class MarkdownSourceFallbackIntegrationTest extends BasePlatformTestCase {
    public void testOptionalDescriptorRegistersTheFallback() {
        assertTrue(FileEditorProvider.EP_FILE_EDITOR_PROVIDER.getExtensionList().stream()
                .anyMatch(p -> p instanceof MarkdownSourceFallback));
    }

    public void testProductionProvidersFollowTheActualRuntimeCapability() {
        var file = myFixture.addFileToProject("README.md", "# Markdown\n").getVirtualFile();
        var providers = FileEditorProviderManager.getInstance().getProviderList(getProject(), file);
        var renderer = MarkdownHtmlPanelProvider.createFromInfo(MarkdownSettings.getInstance(getProject()).getPreviewPanelProviderInfo());
        boolean preview = renderer != null && renderer.isAvailable() == MarkdownHtmlPanelProvider.AvailabilityInfo.AVAILABLE;
        assertFalse(providers.isEmpty());
        assertEquals("Only a capable runtime may offer the browser preview", preview,
                providers.stream().anyMatch(p -> p instanceof MarkdownSplitEditorProvider));
        if (!preview) assertTrue(providers.toString(), providers.stream().allMatch(p -> p instanceof MarkdownSourceFallback));
        assertEquals(!preview, new MarkdownSourceFallback().collectNotificationData(getProject(), file) != null);
    }

    public void testReadAndReopenPreserveTextAndExplicitPreviewPreference() {
        var file = myFixture.addFileToProject("notes.md", "# Notes\n\nOriginal text.\n").getVirtualFile();
        var settings = MarkdownSettings.getInstance(getProject());
        var previous = settings.getSplitLayout();
        var previousRenderer = settings.getPreviewPanelProviderInfo();
        var unavailable = new TestRenderer(false);
        MarkdownHtmlPanelProvider.EP_NAME.getPoint().registerExtension(unavailable, getTestRootDisposable());
        settings.setPreviewPanelProviderInfo(unavailable.getProviderInfo());
        var manager = FileEditorManager.getInstance(getProject());
        try {
            for (var layout : new TextEditorWithPreview.Layout[]{TextEditorWithPreview.Layout.SHOW_PREVIEW,
                    TextEditorWithPreview.Layout.SHOW_EDITOR_AND_PREVIEW, TextEditorWithPreview.Layout.SHOW_EDITOR}) {
                settings.setSplitLayout(layout);
                for (int i = 0; i < 2; i++) {
                    // This verifies the actual provider decision independently of unit-test editor substitution.
                    var providers = FileEditorProviderManager.getInstance().getProviderList(getProject(), file);
                    assertFalse(providers.stream().anyMatch(p -> p instanceof MarkdownSplitEditorProvider));
                    assertEquals(1, providers.size());
                    var fallback = assertInstanceOf(providers.getFirst(), MarkdownSourceFallback.class);
                    var source = fallback.createEditor(getProject(), file);
                    try {
                        assertInstanceOf(source, TextEditor.class);
                        assertTrue(((TextEditor) source).getEditor().getDocument().getText().contains("Original text."));
                    } finally {
                        com.intellij.openapi.application.impl.NonBlockingReadActionImpl.waitForAsyncTaskCompletion();
                        fallback.disposeEditor(source);
                    }
                    var editors = manager.openFile(file, true);
                    assertTrue(editors.length > 0);
                    assertInstanceOf(editors[0], TextEditor.class);
                    assertEquals("# Notes\n\nOriginal text.\n", ((TextEditor) editors[0]).getEditor().getDocument().getText());
                    assertEquals("Capability fallback must not rewrite a user's preview choice", layout, settings.getSplitLayout());
                    assertEquals("The selected renderer must also remain unchanged", unavailable.getProviderInfo(), settings.getPreviewPanelProviderInfo());
                    // Let the platform's asynchronous editor listeners attach before immediate close.
                    com.intellij.openapi.application.impl.NonBlockingReadActionImpl.waitForAsyncTaskCompletion();
                    manager.closeFile(file);
                }
            }
        } finally { manager.closeFile(file); settings.setSplitLayout(previous); settings.setPreviewPanelProviderInfo(previousRenderer); }
    }

    public void testAvailableNonJcefRendererRemainsUsable() {
        var file = myFixture.addFileToProject("native.md", "# Native preview\n").getVirtualFile();
        var settings = MarkdownSettings.getInstance(getProject());
        var previous = settings.getPreviewPanelProviderInfo();
        var available = new TestRenderer(true);
        MarkdownHtmlPanelProvider.EP_NAME.getPoint().registerExtension(available, getTestRootDisposable());
        try {
            settings.setPreviewPanelProviderInfo(available.getProviderInfo());
            var providers = FileEditorProviderManager.getInstance().getProviderList(getProject(), file);
            assertTrue("An available native/third-party renderer must not be hidden just because JCEF is absent",
                    providers.stream().anyMatch(p -> p instanceof MarkdownSplitEditorProvider));
            assertNull(new MarkdownSourceFallback().collectNotificationData(getProject(), file));
            assertEquals(available.getProviderInfo(), settings.getPreviewPanelProviderInfo());
        } finally { settings.setPreviewPanelProviderInfo(previous); }
    }

    public void testUnavailableSelectionFallsBackWithoutReplacingItWithAnotherAvailableRenderer() {
        var file = myFixture.addFileToProject("missing.md", "# Preserve selection\n").getVirtualFile();
        var settings = MarkdownSettings.getInstance(getProject());
        var previous = settings.getPreviewPanelProviderInfo();
        var available = new TestRenderer(true);
        MarkdownHtmlPanelProvider.EP_NAME.getPoint().registerExtension(available, getTestRootDisposable());
        var missing = new MarkdownHtmlPanelProvider.ProviderInfo("Unavailable chosen renderer", "missing.user.preview.Renderer");
        try {
            settings.setPreviewPanelProviderInfo(missing);
            assertTrue(MarkdownHtmlPanelProvider.hasAvailableProviders());
            var providers = FileEditorProviderManager.getInstance().getProviderList(getProject(), file);
            assertFalse(providers.stream().anyMatch(p -> p instanceof MarkdownSplitEditorProvider));
            assertNotNull(new MarkdownSourceFallback().collectNotificationData(getProject(), file));
            assertEquals(missing, settings.getPreviewPanelProviderInfo());
        } finally { settings.setPreviewPanelProviderInfo(previous); }
    }

    private static final class TestRenderer extends MarkdownHtmlPanelProvider {
        private final boolean available;
        TestRenderer(boolean available) { this.available = available; }
        @Override public MarkdownHtmlPanel createHtmlPanel() { throw new AssertionError("Provider selection tests must not instantiate a renderer"); }
        @Override public AvailabilityInfo isAvailable() { return available ? AvailabilityInfo.AVAILABLE : AvailabilityInfo.UNAVAILABLE; }
        @Override public ProviderInfo getProviderInfo() { return new ProviderInfo("Acceptance renderer", getClass().getName()); }
    }

    public void testOtherFileTypesKeepTheirProvidersAndHaveNoMarkdownNotice() {
        var file = myFixture.addFileToProject("ordinary.txt", "Unchanged\n").getVirtualFile();
        var fallback = new MarkdownSourceFallback();
        var providers = FileEditorProviderManager.getInstance().getProviderList(getProject(), file);
        assertFalse(providers.isEmpty());
        assertFalse(fallback.accept(getProject(), file));
        assertNull(fallback.collectNotificationData(getProject(), file));
    }
}
