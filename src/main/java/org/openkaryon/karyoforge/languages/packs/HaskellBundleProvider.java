package org.openkaryon.karyoforge.languages.packs;

import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.fileTypes.impl.FileTypeOverrider;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.plugins.textmate.TextMateFileType;
import org.jetbrains.plugins.textmate.api.TextMateBundleProvider;

import java.io.IOException;
import java.util.List;

public final class HaskellBundleProvider implements TextMateBundleProvider, FileTypeOverrider {
    private static final Logger LOG = Logger.getInstance(HaskellBundleProvider.class);
    private static final List<String> RESOURCES = List.of(
            "package.json", "language-configuration.json", "LICENSE", "syntaxes/haskell.tmLanguage.json");

    @Override
    public @NotNull List<PluginBundle> getBundles() {
        try {
            var bundle = BundledTextMateGrammar.materialize(PathManager.getSystemDir(), "haskell", RESOURCES);
            return List.of(new PluginBundle("KaryoForge Haskell", bundle));
        } catch (IOException failure) {
            LOG.warn("Could not load the Haskell grammar", failure);
            return List.of();
        }
    }

    @Override
    public @Nullable FileType getOverriddenFileType(@NotNull VirtualFile file) {
        // The platform's keyword-table Haskell file type otherwise takes precedence.
        return !file.isDirectory() && LanguagePack.HASKELL.accepts(file.getName()) ? TextMateFileType.INSTANCE : null;
    }
}
