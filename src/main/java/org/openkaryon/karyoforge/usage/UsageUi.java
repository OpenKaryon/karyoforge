package org.openkaryon.karyoforge.usage;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindowManager;
import org.jetbrains.annotations.Nullable;
import org.openkaryon.karyoforge.database.ui.DatabaseEditorBridge;
import org.openkaryon.karyoforge.remote.SlurmJobService;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.openkaryon.karyoforge.usage.UsageCatalog.Capability.*;

/** UI ownership only: preferences never dispose panels, disconnect sessions or stop processes. */
@Service(Service.Level.PROJECT)
public final class UsageUi implements Disposable {
    private static final Map<String, UsageCatalog.Capability> WINDOWS = Map.of(
            "KaryoForge Databases", DATABASES, "KaryoForge Remote", REMOTE_HPC);
    private final Project project;
    private final Map<UsageCatalog.Capability, Set<Retention>> retained = new ConcurrentHashMap<>();
    private final AtomicBoolean scheduled = new AtomicBoolean();
    private volatile boolean disposed;
    public UsageUi(Project project) { this.project = project; }
    public static UsageUi getInstance(Project project) { return project.getService(UsageUi.class); }

    public Retention retain(UsageCatalog.Capability capability) {
        var retention = new Retention(this, capability); Disposer.register(this, retention); return retention;
    }
    public static final class Retention implements Disposable {
        private final UsageUi owner;
        private final UsageCatalog.Capability capability;
        private boolean required, disposed;
        private Retention(UsageUi owner, UsageCatalog.Capability capability) { this.owner = owner; this.capability = capability; }
        public synchronized void setRequired(boolean value) {
            if (disposed || required == value) return;
            required = value; owner.update(this, capability, value);
        }
        @Override public synchronized void dispose() { setRequired(false); disposed = true; }
    }
    private synchronized void update(Retention token, UsageCatalog.Capability capability, boolean value) {
        if (disposed) return;
        var set = retained.computeIfAbsent(capability, unused -> ConcurrentHashMap.newKeySet());
        if (value) set.add(token); else set.remove(token);
        requestRefresh();
    }

    public Set<UsageCatalog.Capability> activeCapabilities() {
        var result = EnumSet.noneOf(UsageCatalog.Capability.class);
        retained.forEach((capability, owners) -> { if (!owners.isEmpty()) result.add(capability); });
        return result;
    }

    public static CapabilityResolver.Request request(@Nullable Project project, @Nullable VirtualFile file) {
        var context = EnumSet.noneOf(UsageCatalog.Capability.class);
        if (file != null && !file.isDirectory()) {
            String name = file.getName().toLowerCase(Locale.ROOT);
            if (name.endsWith(".py") || name.endsWith(".pyi") || name.endsWith(".ipynb")
                    || name.equals("pyproject.toml") || name.equals("setup.cfg") || name.equals("setup.py")
                    || name.equals("pipfile") || name.equals("tox.ini") || name.startsWith("requirements") && name.endsWith(".txt")) context.add(PYTHON_SETUP);
            if (DatabaseEditorBridge.ownsFile(file) || name.endsWith(".sql")) context.add(DATABASES);
            if (name.endsWith(".nf") || name.equals("nextflow.config")) context.add(NEXTFLOW_SETUP);
            if (name.equals("snakefile") || name.endsWith(".smk")) context.add(SNAKEMAKE_SETUP);
            if (name.endsWith(".r") || name.endsWith(".rmd") || name.endsWith(".rproj") || name.equals("renv.lock")) context.add(R_SETUP);
        }
        var ui = project == null ? null : project.getServiceIfCreated(UsageUi.class);
        var active = EnumSet.noneOf(UsageCatalog.Capability.class);
        if (ui != null) active.addAll(ui.activeCapabilities());
        var jobs = project == null ? null : project.getServiceIfCreated(SlurmJobService.class);
        if (jobs != null && !jobs.receipts().isEmpty()) active.add(REMOTE_HPC);
        return UsageCapabilities.request(project, context, active, Set.of());
    }

    public static boolean visible(@Nullable Project project, UsageCatalog.Capability capability, @Nullable VirtualFile file) {
        return project != null && !project.isDisposed() && CapabilityResolver.resolve(request(project, file), capability).visible();
    }
    public static boolean workflowAvailable(Project project, UsageCatalog.Capability capability) {
        if (project.isDisposed()) return false;
        var selected = FileEditorManager.getInstance(project).getSelectedFiles();
        return visible(project, capability, selected.length > 0 ? selected[0] : null);
    }

    public static boolean windowAvailable(Project project, UsageCatalog.Capability capability) {
        if (project.isDisposed()) return false;
        if (visible(project, capability, null)) return true;
        if (capability == REMOTE_HPC && !SlurmJobService.getInstance(project).receipts().isEmpty()) return true;
        // Reading open file identities starts no database connection or notebook/kernel process.
        return Arrays.stream(FileEditorManager.getInstance(project).getOpenFiles())
                .anyMatch(file -> CapabilityResolver.resolve(request(project, file), capability).visible());
    }

    public void requestRefresh() {
        if (disposed || project.isDisposed() || !scheduled.compareAndSet(false, true)) return;
        ApplicationManager.getApplication().invokeLater(() -> {
            scheduled.set(false); if (disposed || project.isDisposed()) return;
            var manager = ToolWindowManager.getInstance(project);
            WINDOWS.forEach((id, capability) -> {
                var window = manager.getToolWindow(id);
                if (window == null || window.isDisposed()) return;
                boolean wanted = window.isVisible() || windowAvailable(project, capability);
                if (window.isAvailable() != wanted) window.setAvailable(wanted);
            });
        }, ModalityState.any());
    }

    public static void preferencesChanged(@Nullable Project project) {
        var app = ApplicationManager.getApplication(); if (app == null || app.isDisposed()) return;
        app.invokeLater(() -> {
            if (app.isDisposed()) return;
            for (var target : project == null ? ProjectManager.getInstance().getOpenProjects() : new Project[]{project}) {
                if (target.isDisposed()) continue;
                var ui = target.getServiceIfCreated(UsageUi.class); if (ui != null) ui.requestRefresh();
            }
        }, ModalityState.any());
    }
    @Override public synchronized void dispose() { disposed = true; retained.clear(); }
}
