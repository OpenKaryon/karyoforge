package org.openkaryon.karyoforge.settings;

import com.intellij.codeInspection.InspectionSuppressor;
import com.intellij.codeInspection.SuppressQuickFix;
import com.intellij.ide.scratch.ScratchUtil;
import com.intellij.openapi.fileTypes.PlainTextFileType;
import com.intellij.openapi.fileTypes.UnknownFileType;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.roots.GeneratedSourcesFilter;
import com.intellij.psi.PsiElement;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Set;

/** Suppresses only optional style/unused checks in non-source contexts. */
public final class NoiseInspectionSuppressor implements InspectionSuppressor, DumbAware {
    private static final Set<String> OPTIONAL_CHECKS = Set.of(
            "PyUnusedImports", "PyUnusedLocal", "PyPep8", "PyPep8Naming",
            "unused", "UnusedImport", "InconsistentLineSeparators");

    @Override
    public boolean isSuppressedFor(@NotNull PsiElement element, @NotNull String toolId) {
        if (!EditorPreferences.getInstance().isReduceInspectionNoiseEnabled() || !OPTIONAL_CHECKS.contains(toolId)) {
            return false;
        }
        var psiFile = element.getContainingFile();
        if (psiFile == null) return false;
        var file = psiFile.getOriginalFile().getVirtualFile();
        if (file == null) return false;
        return ScratchUtil.isScratch(file)
                || file.getFileType() == UnknownFileType.INSTANCE
                || file.getFileType() == PlainTextFileType.INSTANCE
                || GeneratedSourcesFilter.isGeneratedSourceByAnyFilter(file, element.getProject());
    }

    @Override
    public SuppressQuickFix @NotNull [] getSuppressActions(@Nullable PsiElement element, @NotNull String toolId) {
        return new SuppressQuickFix[0];
    }
}
