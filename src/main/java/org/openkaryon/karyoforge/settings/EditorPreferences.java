package org.openkaryon.karyoforge.settings;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import org.jetbrains.annotations.NotNull;

/** Application preferences that overlay editing behavior without changing project profiles. */
@Service(Service.Level.APP)
@State(name = "org.openkaryon.karyoforge.editor", storages = @Storage("karyoforge-editor.xml"))
public final class EditorPreferences implements PersistentStateComponent<EditorPreferences.Snapshot> {
    private volatile boolean hideJetBrainsAiToolbar = true;
    private volatile boolean reduceInspectionNoise = true;
    private volatile boolean spellingEnabled;
    private volatile boolean lightweightPythonAnalysisEnabled = true;
    // Also read by the checked standalone Python runtime, outside the plugin class loader.
    private static final String DEFER_PIP = "karyoforge.python.defer.pip.catalogue";

    public boolean isLightweightPythonAnalysisEnabled() { return lightweightPythonAnalysisEnabled; }
    public void setLightweightPythonAnalysisEnabled(boolean enabled) { lightweightPythonAnalysisEnabled = enabled; }

    public boolean isPackageCatalogueDeferred() {
        return PropertiesComponent.getInstance().getBoolean(DEFER_PIP, true);
    }

    public void setPackageCatalogueDeferred(boolean deferred) {
        PropertiesComponent.getInstance().setValue(DEFER_PIP, deferred, true);
    }

    public static EditorPreferences getInstance() {
        return ApplicationManager.getApplication().getService(EditorPreferences.class);
    }

    public boolean isHideJetBrainsAiToolbarEnabled() { return hideJetBrainsAiToolbar; }
    public void setHideJetBrainsAiToolbarEnabled(boolean enabled) { hideJetBrainsAiToolbar = enabled; }

    public boolean isReduceInspectionNoiseEnabled() { return reduceInspectionNoise; }
    public void setReduceInspectionNoiseEnabled(boolean enabled) { reduceInspectionNoise = enabled; }

    public boolean isSpellingEnabled() {
        return spellingEnabled;
    }

    public void setSpellingEnabled(boolean enabled) {
        spellingEnabled = enabled;
    }

    @Override
    public @NotNull Snapshot getState() {
        var snapshot = new Snapshot();
        snapshot.hideJetBrainsAiToolbar = hideJetBrainsAiToolbar;
        snapshot.reduceInspectionNoise = reduceInspectionNoise;
        snapshot.spellingEnabled = spellingEnabled;
        snapshot.lightweightPythonAnalysisEnabled = lightweightPythonAnalysisEnabled;
        return snapshot;
    }

    @Override
    public void loadState(@NotNull Snapshot snapshot) {
        hideJetBrainsAiToolbar = snapshot.hideJetBrainsAiToolbar;
        reduceInspectionNoise = snapshot.reduceInspectionNoise;
        spellingEnabled = snapshot.spellingEnabled;
        lightweightPythonAnalysisEnabled = snapshot.lightweightPythonAnalysisEnabled;
    }

    public static final class Snapshot {
        public boolean hideJetBrainsAiToolbar = true;
        public boolean reduceInspectionNoise = true;
        public boolean spellingEnabled;
        public boolean lightweightPythonAnalysisEnabled = true;
    }
}
