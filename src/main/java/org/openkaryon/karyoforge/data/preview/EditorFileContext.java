package org.openkaryon.karyoforge.data.preview;

import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.PlatformDataKeys;
import com.intellij.openapi.actionSystem.UiDataProvider;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import javax.swing.JComponent;

/** Read-only native surfaces expose their own file without borrowing a text editor or document. */
public final class EditorFileContext {
    private EditorFileContext() {}
    public static JComponent wrap(JComponent component, Project project, VirtualFile file, FileEditor editor) {
        return UiDataProvider.wrapComponent(component, sink -> {
            if (project.isDisposed() || !editor.isValid() || !file.isValid()) return;
            sink.set(CommonDataKeys.PROJECT, project);
            sink.set(CommonDataKeys.VIRTUAL_FILE, file);
            sink.set(CommonDataKeys.VIRTUAL_FILE_ARRAY, new VirtualFile[]{file});
            sink.set(PlatformDataKeys.FILE_EDITOR, editor);
        });
    }
}
