package org.openkaryon.karyoforge.usage;

import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.components.StoragePathMacros;
import com.intellij.openapi.project.Project;
import org.jdom.Element;
import org.jetbrains.annotations.NotNull;

@Service(Service.Level.PROJECT)
@State(name = "org.openkaryon.karyoforge.projectUsage", storages = @Storage(StoragePathMacros.WORKSPACE_FILE))
public final class ProjectUsagePreferences implements PersistentStateComponent<Element> {
    private final Project project;
    public ProjectUsagePreferences(Project project) { this.project = project; }
    private final UsageStateStore store = new UsageStateStore();
    public static ProjectUsagePreferences getInstance(Project project) { return project.getService(ProjectUsagePreferences.class); }
    public UsageSnapshot snapshot() { return store.snapshot(); }
    public void applyOverride(long revision, UsageSelection selection) {
        store.apply(revision, selection, true, UsageSnapshot.Onboarding.COMPLETED, true); UsageUi.preferencesChanged(project);
    }
    public void useApplicationDefaults(long revision) { store.clearProjectOverride(revision); UsageUi.preferencesChanged(project); }
    @Override public @NotNull Element getState() { return store.save(); }
    @Override public void loadState(@NotNull Element state) { store.load(state); UsageUi.preferencesChanged(project); }
}
