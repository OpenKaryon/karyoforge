package org.openkaryon.karyoforge.languages.markdown;

import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorProvider;
import com.intellij.openapi.fileEditor.FileEditorPolicy;
import com.intellij.openapi.fileEditor.impl.text.TextEditorProvider;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.EditorNotificationPanel;
import com.intellij.ui.EditorNotificationProvider;
import org.intellij.plugins.markdown.settings.MarkdownSettings;
import org.intellij.plugins.markdown.ui.preview.MarkdownHtmlPanelProvider;
import org.intellij.plugins.markdown.lang.MarkdownFileType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import java.util.function.Function;

/** Use the native Markdown source editor when the selected renderer cannot provide preview.
 * No Markdown setting or saved editor state is rewritten; an available renderer keeps
 * the user's preview choice, including when reopening the same project in JetBrains.
 */
public final class MarkdownSourceFallback implements FileEditorProvider, EditorNotificationProvider, DumbAware {
    private static boolean sourceOnly(Project project, VirtualFile file) {
        if (file.getFileType() != MarkdownFileType.INSTANCE) return false;
        var settings = MarkdownSettings.getInstance(project);
        var chosenClass = settings.getPreviewPanelProviderInfo().getClassName();
        // createFromInfo() substitutes another provider when a saved provider is
        // missing. Resolve the saved identity exactly, without changing its meaning.
        var selected = MarkdownHtmlPanelProvider.getProviders().stream()
                .filter(p -> p.getProviderInfo().getClassName().equals(chosenClass))
                .findFirst().orElse(null);
        // JCEF absence does not imply absence of preview: the platform also has
        // native Compose and third-party providers. Preserve an available selected
        // renderer, and don't let upstream silently replace an unavailable user's
        // selection with a different renderer and persist that change.
        return selected == null || selected.isAvailable() != MarkdownHtmlPanelProvider.AvailabilityInfo.AVAILABLE;
    }

    @Override public boolean accept(@NotNull Project project, @NotNull VirtualFile file) {
        return sourceOnly(project, file) && TextEditorProvider.getInstance().accept(project, file);
    }

    @Override public @NotNull String getEditorTypeId() { return "karyoforge-markdown-source"; }

    @Override public @NotNull FileEditorPolicy getPolicy() { return FileEditorPolicy.HIDE_OTHER_EDITORS; }

    @Override public @NotNull FileEditor createEditor(@NotNull Project project, @NotNull VirtualFile file) {
        return TextEditorProvider.getInstance().createEditor(project, file);
    }

    @Override public void disposeEditor(@NotNull FileEditor editor) {
        TextEditorProvider.getInstance().disposeEditor(editor);
    }

    @Override public @Nullable Function<? super FileEditor, ? extends JComponent> collectNotificationData(@NotNull Project project, @NotNull VirtualFile file) {
        if (!sourceOnly(project, file)) return null;
        return editor -> new EditorNotificationPanel(editor, EditorNotificationPanel.Status.Info)
                .text("Markdown source view. The selected preview is unavailable.");
    }
}
