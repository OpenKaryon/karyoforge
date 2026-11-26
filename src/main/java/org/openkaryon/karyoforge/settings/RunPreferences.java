package org.openkaryon.karyoforge.settings;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.RoamingType;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.options.advanced.AdvancedSettings;
import org.jetbrains.annotations.NotNull;

@Service(Service.Level.APP)
@State(name = "org.openkaryon.karyoforge.runPreferences",
        storages = @Storage(value = "karyoforge-run-preferences.xml", roamingType = RoamingType.DISABLED))
public final class RunPreferences implements PersistentStateComponent<RunPreferences.Snapshot> {
    static final String TEMPORARY_LIMIT_KEY = "temporary.configurations.limit";
    static final int INCREASED_LIMIT = 25;

    private volatile boolean storeInProject = true;
    private boolean increaseTemporaryLimit = true;
    private int previousTemporaryLimit = -1;

    static RunPreferences getInstance() {
        return ApplicationManager.getApplication().getService(RunPreferences.class);
    }

    boolean storesNewRunsInProject() {
        return storeInProject;
    }

    synchronized void apply(boolean storeInProject, boolean increaseTemporaryLimit) {
        this.storeInProject = storeInProject;
        this.increaseTemporaryLimit = increaseTemporaryLimit;
        applyTemporaryLimit();
    }

    synchronized void applyTemporaryLimit() {
        int current = AdvancedSettings.getInt(TEMPORARY_LIMIT_KEY);
        if (increaseTemporaryLimit) {
            int stock = AdvancedSettings.getDefaultInt(TEMPORARY_LIMIT_KEY);
            if (previousTemporaryLimit < 0 && current == stock && stock < INCREASED_LIMIT) {
                AdvancedSettings.setInt(TEMPORARY_LIMIT_KEY, INCREASED_LIMIT);
                previousTemporaryLimit = current;
            }
        } else if (previousTemporaryLimit >= 0) {
            if (current == INCREASED_LIMIT) {
                AdvancedSettings.setInt(TEMPORARY_LIMIT_KEY, previousTemporaryLimit);
            }
            previousTemporaryLimit = -1;
        }
    }

    @Override
    public synchronized @NotNull Snapshot getState() {
        var snapshot = new Snapshot();
        snapshot.storeInProject = storeInProject;
        snapshot.increaseTemporaryLimit = increaseTemporaryLimit;
        snapshot.previousTemporaryLimit = previousTemporaryLimit;
        return snapshot;
    }

    @Override
    public synchronized void loadState(@NotNull Snapshot snapshot) {
        storeInProject = snapshot.storeInProject;
        increaseTemporaryLimit = snapshot.increaseTemporaryLimit;
        previousTemporaryLimit = snapshot.previousTemporaryLimit;
    }

    public static final class Snapshot {
        public boolean storeInProject = true;
        public boolean increaseTemporaryLimit = true;
        public int previousTemporaryLimit = -1;
    }
}
