package org.openkaryon.karyoforge.biology.genome;

import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorPolicy;
import com.intellij.openapi.fileEditor.FileEditorProvider;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.openkaryon.karyoforge.data.preview.PreviewFiles;

/** Available on matching local files; existing Preview/Text selection remains authoritative. */
public final class GenomeEditorProvider implements FileEditorProvider, DumbAware {
    public static final String ID = "org.openkaryon.karyoforge.biology.genome";
    @Override public boolean accept(@NotNull Project project, @NotNull VirtualFile file) {
        if (file.isDirectory() || !file.isInLocalFileSystem()) return false;
        return switch (PreviewFiles.extension(file.getName())) { case "fa", "fasta", "fna", "faa", "fas" -> true; default -> false; };
    }
    @Override public @NotNull FileEditor createEditor(@NotNull Project project, @NotNull VirtualFile file) {
        if (!accept(project, file)) throw new IllegalArgumentException("Indexed FASTA Genome requires a supported local FASTA source.");
        return new GenomeEditor(project, file);
    }
    @Override public @NotNull String getEditorTypeId() { return ID; }
    @Override public @NotNull FileEditorPolicy getPolicy() { return FileEditorPolicy.NONE; }
}
