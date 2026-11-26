package org.openkaryon.karyoforge.languages.packs;

import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.plugins.textmate.api.TextMateBundleProvider;

import java.io.IOException;
import java.util.List;

public final class WdlBundleProvider implements TextMateBundleProvider {
    private static final Logger LOG = Logger.getInstance(WdlBundleProvider.class);
    private static final List<String> RESOURCES = List.of(
            "package.json", "language-configuration.json", "LICENSE", "syntaxes/wdl.tmLanguage.json");

    @Override
    public @NotNull List<PluginBundle> getBundles() {
        try {
            var bundle = BundledTextMateGrammar.materialize(PathManager.getSystemDir(), "wdl", RESOURCES);
            return List.of(new PluginBundle("KaryoForge WDL", bundle));
        } catch (IOException failure) {
            LOG.warn("Could not load the WDL grammar", failure);
            return List.of();
        }
    }
}
