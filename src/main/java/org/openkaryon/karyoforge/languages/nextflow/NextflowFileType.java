package org.openkaryon.karyoforge.languages.nextflow;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.fileTypes.LanguageFileType;
import org.jetbrains.annotations.NotNull;

import javax.swing.Icon;

public final class NextflowFileType extends LanguageFileType {
    public static final NextflowFileType INSTANCE = new NextflowFileType();

    private NextflowFileType() {
        super(NextflowLanguage.INSTANCE);
    }

    @Override public @NotNull String getName() { return "KaryoForge Nextflow"; }
    @Override public @NotNull String getDescription() { return "Nextflow script or configuration"; }
    @Override public @NotNull String getDefaultExtension() { return "nf"; }
    @Override public Icon getIcon() { return AllIcons.FileTypes.Text; }
}
