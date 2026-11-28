package org.openkaryon.karyoforge.data.preview;

import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.fileTypes.PlainTextFileType;
import com.intellij.openapi.fileTypes.UnknownFileType;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Unknown compressed previews stay binary; existing user and platform associations remain authoritative. */
public final class PreviewFileTypes {
    private PreviewFileTypes() {}
    private static final FileType COMPRESSED = new FileType() {
        @Override public @NotNull String getName() { return "KaryoForge compressed record data"; }
        @Override public @NotNull String getDescription() { return "Compressed local UTF-8 record data"; }
        @Override public @NotNull String getDefaultExtension() { return "gz"; }
        @Override public @Nullable javax.swing.Icon getIcon() { return null; }
        @Override public boolean isBinary() { return true; }
    };
    public static @Nullable FileType forUnknown(@NotNull VirtualFile file) {
        if (FileTypeManager.getInstance().getFileTypeByFileName(file.getName()) != UnknownFileType.INSTANCE) return null;
        return PreviewFiles.compressed(file.getName()) ? COMPRESSED : PlainTextFileType.INSTANCE;
    }
}
