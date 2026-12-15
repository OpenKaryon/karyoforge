package org.openkaryon.karyoforge.notebook.editor;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiManager;
import com.jetbrains.python.psi.impl.PyExpressionCodeFragmentImpl;
import org.jetbrains.annotations.Nullable;

/** An in-memory Python source whose notebook context survives project-root/PSI invalidation. */
final class NotebookPythonSource extends PyExpressionCodeFragmentImpl {
    private final VirtualFile notebook;

    NotebookPythonSource(Project project, VirtualFile notebook, String source) {
        super(project, "notebook-cell.py", source, true);
        this.notebook = notebook;
    }

    @Override public @Nullable PsiElement getContext() {
        // A stored raw JSON PsiFile can become invalid when the SDK/project roots change.
        // Resolve its current PSI by stable VFS identity; never register a hidden module or .py file.
        return notebook == null || !notebook.isValid() || getProject().isDisposed()
                ? null : PsiManager.getInstance(getProject()).findFile(notebook);
    }
}
