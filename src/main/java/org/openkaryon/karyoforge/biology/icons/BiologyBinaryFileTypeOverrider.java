package org.openkaryon.karyoforge.biology.icons;

import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.fileTypes.UnknownFileType;
import com.intellij.openapi.fileTypes.impl.FileTypeOverrider;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import javax.swing.Icon;
import java.util.EnumMap;
import java.util.Locale;

/** Explicit binary format identity avoids content detection and preserves user associations. */
public final class BiologyBinaryFileTypeOverrider implements FileTypeOverrider {
    private static final EnumMap<BiologyIconKind, FileType> TYPES = new EnumMap<>(BiologyIconKind.class);
    static {
        for (var kind : new BiologyIconKind[]{BiologyIconKind.BAM, BiologyIconKind.CRAM, BiologyIconKind.VARIANT, BiologyIconKind.H5AD}) {
            String extension = switch (kind) { case BAM -> "bam";case CRAM -> "cram";case VARIANT -> "bcf";default -> "h5ad"; };
            TYPES.put(kind, new FileType() {
                @Override public @NotNull String getName() { return "KaryoForge " + extension.toUpperCase(Locale.ROOT) + " data"; }
                @Override public @NotNull String getDescription() { return kind.description; }
                @Override public @NotNull String getDefaultExtension() { return extension; }
                @Override public @NotNull Icon getIcon() { return BiologyFormatIcon.forKind(kind); }
                @Override public boolean isBinary() { return true; }
            });
        }
    }
    @Override public @Nullable FileType getOverriddenFileType(@NotNull VirtualFile file) {
        if (file.isDirectory() || !file.isInLocalFileSystem()) return null;
        String name = file.getName().toLowerCase(Locale.ROOT);
        if (!name.endsWith(".bam") && !name.endsWith(".cram") && !name.endsWith(".bcf") && !name.endsWith(".h5ad")) return null;
        if (FileTypeManager.getInstance().getFileTypeByFileName(file.getName()) != UnknownFileType.INSTANCE) return null;
        return TYPES.get(BiologyIconKind.detect(name));
    }
}
