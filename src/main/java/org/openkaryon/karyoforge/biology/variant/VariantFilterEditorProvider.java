package org.openkaryon.karyoforge.biology.variant;

import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorPolicy;
import com.intellij.openapi.fileEditor.FileEditorProvider;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import java.util.Locale;

/** A passive companion to the existing text, preview and indexed genome editors. */
public final class VariantFilterEditorProvider implements FileEditorProvider, DumbAware {
    public static final String ID = "org.openkaryon.karyoforge.biology.variant.filter";
    static boolean accepts(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".vcf") || lower.endsWith(".vcf.gz") || lower.endsWith(".vcf.bgz") || lower.endsWith(".vcf.bgzf");
    }
    @Override public boolean accept(@NotNull Project project, @NotNull VirtualFile file) {return !file.isDirectory() && file.isInLocalFileSystem() && accepts(file.getName());}
    @Override public @NotNull FileEditor createEditor(@NotNull Project project, @NotNull VirtualFile file) {
        if (!accept(project, file)) throw new IllegalArgumentException("Variant Filter requires a local VCF source.");
        return new VariantFilterEditor(project, file);
    }
    @Override public @NotNull String getEditorTypeId() {return ID;}
    @Override public @NotNull FileEditorPolicy getPolicy() {return FileEditorPolicy.NONE;}
}
