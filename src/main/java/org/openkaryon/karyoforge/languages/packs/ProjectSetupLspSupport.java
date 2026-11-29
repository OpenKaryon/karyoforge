package org.openkaryon.karyoforge.languages.packs;

import org.openkaryon.karyoforge.languages.nextflow.NextflowServerConfigurable;
import org.openkaryon.karyoforge.setup.SetupLanguageSupport;

/** Registered only by the optional LSP4IJ descriptor. */
public final class ProjectSetupLspSupport implements SetupLanguageSupport {
    @Override public void apply(LanguagePack pack, LanguagePackSettings.Profile profile) { LanguagePacksConfigurable.applyProfile(pack, profile); }
    @Override public void applyNextflow(String command) { NextflowServerConfigurable.applyCommand(command); }
    @Override public void showSettings(com.intellij.openapi.project.Project project, boolean nextflow) {
        if (nextflow) com.intellij.openapi.options.ShowSettingsUtil.getInstance().editConfigurable(project, new NextflowServerConfigurable());
        else com.intellij.openapi.options.ShowSettingsUtil.getInstance().editConfigurable(project, new LanguagePacksConfigurable());
    }
}
