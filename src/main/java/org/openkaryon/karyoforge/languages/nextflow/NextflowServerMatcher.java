package org.openkaryon.karyoforge.languages.nextflow;

import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.redhat.devtools.lsp4ij.AbstractDocumentMatcher;
import org.jetbrains.annotations.NotNull;

public final class NextflowServerMatcher extends AbstractDocumentMatcher {
    @Override
    public boolean match(@NotNull VirtualFile file, @NotNull Project project) {
        return isLocalNextflowFile(file)
                && !NextflowServerSettings.getInstance().command().isBlank()
                && TrustedProjects.isProjectTrusted(project);
    }

    static boolean isLocalNextflowFile(VirtualFile file) {
        return file.isInLocalFileSystem() && file.getFileType() == NextflowFileType.INSTANCE;
    }
}
