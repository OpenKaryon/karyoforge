package org.openkaryon.karyoforge.setup;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.*;
import org.jetbrains.annotations.NotNull;

@Service(Service.Level.APP)
@State(name = "org.openkaryon.karyoforge.projectSetup", storages = @Storage("karyoforge-project-setup.xml"))
public final class SetupPreferences implements PersistentStateComponent<SetupPreferences.Snapshot> {
    private volatile boolean offerOnOpen = true;
    public static SetupPreferences getInstance() { return ApplicationManager.getApplication().getService(SetupPreferences.class); }
    public boolean offersOnOpen() { return offerOnOpen; }
    public void setOfferOnOpen(boolean value) { offerOnOpen = value; }
    @Override public @NotNull Snapshot getState() { var result = new Snapshot(); result.offerOnOpen = offerOnOpen; return result; }
    @Override public void loadState(@NotNull Snapshot state) { offerOnOpen = state.offerOnOpen; }
    public static final class Snapshot { public boolean offerOnOpen = true; }
}
