package org.openkaryon.karyoforge.setup;

import com.intellij.openapi.extensions.ExtensionPointName;
import org.openkaryon.karyoforge.languages.packs.LanguagePack;
import org.openkaryon.karyoforge.languages.packs.LanguagePackSettings;

/** Optional LSP adapter; the core assessment and native Python setup do not load LSP4IJ. */
public interface SetupLanguageSupport {
    ExtensionPointName<SetupLanguageSupport> EP = ExtensionPointName.create("org.openkaryon.karyoforge.setupLanguageSupport");
    static SetupLanguageSupport current() { return EP.getExtensionList().stream().findFirst().orElse(null); }
    void apply(LanguagePack pack, LanguagePackSettings.Profile profile);
    void applyNextflow(String command);
    void showSettings(com.intellij.openapi.project.Project project, boolean nextflow);
}
