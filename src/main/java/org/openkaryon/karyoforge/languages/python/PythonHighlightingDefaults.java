package org.openkaryon.karyoforge.languages.python;

import com.intellij.codeInsight.daemon.impl.analysis.DefaultHighlightingSettingProvider;
import com.intellij.codeInsight.daemon.impl.analysis.FileHighlightingSetting;
import com.intellij.openapi.fileTypes.LanguageFileType;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.jetbrains.python.PythonLanguage;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.openkaryon.karyoforge.settings.EditorPreferences;

/** Use the native Syntax level, without constructing background inspection visitors.
 * Indexing, reference resolution and completion stay enabled. Explicit per-file
 * highlighting levels take precedence in the platform's manager.
 */
public final class PythonHighlightingDefaults extends DefaultHighlightingSettingProvider implements DumbAware {
    @Override public @Nullable FileHighlightingSetting getDefaultSetting(@NotNull Project project,
                                                                         @NotNull VirtualFile file) {
        if (EditorPreferences.getInstance().isLightweightPythonAnalysisEnabled()
                && file.getFileType() instanceof LanguageFileType type
                && type.getLanguage().isKindOf(PythonLanguage.getInstance())) {
            return FileHighlightingSetting.SKIP_INSPECTION;
        }
        return null;
    }
}
