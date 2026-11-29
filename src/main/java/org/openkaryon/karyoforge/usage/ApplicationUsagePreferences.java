package org.openkaryon.karyoforge.usage;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.RoamingType;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import org.jdom.Element;
import org.jetbrains.annotations.NotNull;

@Service(Service.Level.APP)
@State(name = "org.openkaryon.karyoforge.usage", storages = @Storage(
        value = "karyoforge-usage.xml", roamingType = RoamingType.DISABLED))
public final class ApplicationUsagePreferences implements PersistentStateComponent<Element> {
    private final UsageStateStore store = new UsageStateStore();
    public static ApplicationUsagePreferences getInstance() {
        return ApplicationManager.getApplication().getService(ApplicationUsagePreferences.class);
    }
    public UsageSnapshot snapshot() { return store.snapshot(); }
    public void finish(long revision, UsageSelection selection) {
        store.apply(revision, selection, false, UsageSnapshot.Onboarding.COMPLETED, true); UsageUi.preferencesChanged(null);
    }
    public void dismissOnboarding(long revision) { store.dismissOnboarding(revision); }
    @Override public @NotNull Element getState() { return store.save(); }
    @Override public void loadState(@NotNull Element state) { store.load(state); UsageUi.preferencesChanged(null); }
}
