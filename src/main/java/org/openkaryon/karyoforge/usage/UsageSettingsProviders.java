package org.openkaryon.karyoforge.usage;

import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.options.ConfigurableProvider;
import org.openkaryon.karyoforge.remote.RemoteHostsConfigurable;
import org.openkaryon.karyoforge.settings.BuildImportConfigurable;
import java.util.Set;

/** Fixed application scope; project-specific tools keep their explicit native editor dialogs. */
public final class UsageSettingsProviders {
    private UsageSettingsProviders() {}
    public static boolean application(UsageCatalog.Capability capability) {
        return CapabilityResolver.resolve(UsageCapabilities.request(null, Set.of(), Set.of(), Set.of()), capability).visible();
    }
    public static final class Remote extends ConfigurableProvider {
        @Override public boolean canCreateConfigurable() { return application(UsageCatalog.Capability.REMOTE_HPC); }
        @Override public Configurable createConfigurable() { return new RemoteHostsConfigurable(); }
    }
    public static final class Imports extends ConfigurableProvider {
        @Override public boolean canCreateConfigurable() {
            return application(UsageCatalog.Capability.BUILD_WORKFLOWS) || application(UsageCatalog.Capability.JVM_SETUP);
        }
        @Override public Configurable createConfigurable() { return new BuildImportConfigurable(); }
    }
}
