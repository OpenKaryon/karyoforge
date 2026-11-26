package org.openkaryon.karyoforge.languages.packs;

import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.plugins.textmate.api.TextMateBundleProvider;

import java.io.IOException;
import java.util.List;

public final class M68kBundleProvider implements TextMateBundleProvider {
    private static final Logger LOG = Logger.getInstance(M68kBundleProvider.class);
    static final List<String> RESOURCES = List.of("package.json", "language-configuration.json", "syntaxes/m68k.tmLanguage.json");

    @Override
    public @NotNull List<PluginBundle> getBundles() {
        try {
            return List.of(new PluginBundle("KaryoForge Motorola 68k",
                    BundledTextMateGrammar.materialize(PathManager.getSystemDir(), "m68k", RESOURCES)));
        } catch (IOException failure) {
            LOG.warn("Could not load the Motorola 68k grammar", failure);
            return List.of();
        }
    }
}
