package org.openkaryon.karyoforge.languages.packs;

import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.options.ConfigurableProvider;
import org.openkaryon.karyoforge.languages.nextflow.NextflowServerConfigurable;
import org.openkaryon.karyoforge.usage.UsageCatalog;
import org.openkaryon.karyoforge.usage.UsageSettingsProviders;

/** Optional descriptor ownership keeps all LSP4IJ linkage out of the core UI service. */
public final class UsageLanguageSettingsProviders {
    private UsageLanguageSettingsProviders() {}
    public static final class Packs extends ConfigurableProvider {
        @Override public boolean canCreateConfigurable() { return UsageSettingsProviders.application(UsageCatalog.Capability.LANGUAGE_SERVERS); }
        @Override public Configurable createConfigurable() { return new LanguagePacksConfigurable(true); }
    }
    public static final class Nextflow extends ConfigurableProvider {
        @Override public boolean canCreateConfigurable() { return UsageSettingsProviders.application(UsageCatalog.Capability.NEXTFLOW_SETUP); }
        @Override public Configurable createConfigurable() { return new NextflowServerConfigurable(); }
    }
}
