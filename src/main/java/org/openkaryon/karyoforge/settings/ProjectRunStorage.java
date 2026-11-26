package org.openkaryon.karyoforge.settings;

import com.intellij.execution.RunManager;
import com.intellij.execution.RunManagerListener;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.io.FileUtil;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;

@Service(Service.Level.PROJECT)
public final class ProjectRunStorage implements RunManagerListener, Disposable {
    private enum Registration { OBSERVED, AWAITING_SAVE }

    private final Project project;
    private final RunManager manager;
    private final Map<RunnerAndConfigurationSettings, Registration> registrations = new IdentityHashMap<>();

    public ProjectRunStorage(Project project) {
        this.project = project;
        manager = RunManager.getInstance(project);
        for (var settings : manager.getAllSettings()) {
            registrations.put(settings, Registration.OBSERVED);
        }
        project.getMessageBus().connect(this).subscribe(RunManagerListener.TOPIC, this);
    }

    @Override
    public void runConfigurationAdded(@NotNull RunnerAndConfigurationSettings settings) {
        boolean enabled = RunPreferences.getInstance().storesNewRunsInProject();
        boolean temporary = settings.isTemporary();
        var registration = enabled && temporary ? Registration.AWAITING_SAVE : Registration.OBSERVED;
        synchronized (registrations) {
            if (registrations.putIfAbsent(settings, registration) != null) return;
        }
        if (enabled && !temporary) {
            storeInProject(settings);
        }
    }

    @Override
    public void runConfigurationChanged(@NotNull RunnerAndConfigurationSettings settings) {
        if (settings.isTemporary()) return;
        synchronized (registrations) {
            if (!registrations.replace(settings, Registration.AWAITING_SAVE, Registration.OBSERVED)) return;
        }
        if (RunPreferences.getInstance().storesNewRunsInProject()) {
            storeInProject(settings);
        }
    }

    private void storeInProject(RunnerAndConfigurationSettings settings) {
        String basePath = project.getBasePath();
        if (basePath == null || project.isDisposed() || settings.isTemplate()
                || !settings.getType().isManaged() || !settings.isStoredInLocalWorkspace()
                || !manager.hasSettings(settings)) {
            return;
        }

        String name = FileUtil.sanitizeFileName(settings.getName());
        if (name.isBlank()) name = "run";
        int prefixLength = Math.min(48, name.codePointCount(0, name.length()));
        String fileName = name.substring(0, name.offsetByCodePoints(0, prefixLength))
                + "-" + UUID.randomUUID() + ".run.xml";
        var path = Path.of(basePath, ".run", fileName);
        settings.storeInArbitraryFileInProject(FileUtil.toSystemIndependentName(path.toString()));
        // Re-register after recording the decision so the native storage manager sees the new path.
        manager.addConfiguration(settings);
    }

    @Override
    public void runConfigurationRemoved(@NotNull RunnerAndConfigurationSettings settings) {
        synchronized (registrations) {
            registrations.remove(settings);
        }
    }

    @Override
    public void dispose() {
        synchronized (registrations) {
            registrations.clear();
        }
    }
}
