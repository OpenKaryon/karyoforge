package org.openkaryon.karyoforge.languages.nextflow;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.RoamingType;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import org.jetbrains.annotations.NotNull;

@Service(Service.Level.APP)
@State(name = "KaryoForgeNextflow", storages = @Storage(value = "karyoforge-nextflow.xml", roamingType = RoamingType.DISABLED))
public final class NextflowServerSettings implements PersistentStateComponent<NextflowServerSettings.Settings> {
    private volatile String command = "";

    public static NextflowServerSettings getInstance() {
        return ApplicationManager.getApplication().getService(NextflowServerSettings.class);
    }

    public String command() {
        return command;
    }

    void setCommand(@NotNull String value) {
        command = value.strip();
    }

    @Override
    public @NotNull Settings getState() {
        var state = new Settings();
        state.command = command;
        return state;
    }

    @Override
    public void loadState(@NotNull Settings state) {
        setCommand(state.command);
    }

    public static final class Settings {
        public String command = "";
    }
}
