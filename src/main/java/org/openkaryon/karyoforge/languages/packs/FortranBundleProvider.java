package org.openkaryon.karyoforge.languages.packs;

import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.plugins.textmate.api.TextMateBundleProvider;

import java.io.IOException;
import java.util.List;

public final class FortranBundleProvider implements TextMateBundleProvider {
    private static final Logger LOG = Logger.getInstance(FortranBundleProvider.class);
    private static final List<String> RESOURCES = List.of("package.json", "language-configuration.json", "LICENSE",
            "syntaxes/fortran_free-form.tmLanguage.json", "syntaxes/fortran_fixed-form.tmLanguage.json");

    @Override
    public @NotNull List<PluginBundle> getBundles() {
        try {
            var bundle = BundledTextMateGrammar.materialize(PathManager.getSystemDir(), "fortran", RESOURCES);
            return List.of(new PluginBundle("KaryoForge Fortran", bundle));
        } catch (IOException failure) {
            LOG.warn("Could not load the Fortran grammars", failure);
            return List.of();
        }
    }
}
