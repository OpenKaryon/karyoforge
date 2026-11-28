package org.openkaryon.karyoforge.biology.icons;

import com.intellij.ide.FileIconProvider;
import com.intellij.openapi.fileTypes.LanguageFileType;
import com.intellij.openapi.fileTypes.PlainTextFileType;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import javax.swing.Icon;

/** Native format glyphs retain the icon chosen by an owning language plugin. */
public final class BiologyFileIconProvider implements FileIconProvider, DumbAware {
    @Override public @Nullable Icon getIcon(@NotNull VirtualFile file, int flags, @Nullable Project project) {
        if (file.isDirectory()) return null;
        var kind = BiologyIconKind.detect(file.getName());
        if (kind == null) return null;
        var type = file.getFileType();
        if (type instanceof LanguageFileType && type != PlainTextFileType.INSTANCE) return null;
        return BiologyFormatIcon.forKind(kind);
    }
}
