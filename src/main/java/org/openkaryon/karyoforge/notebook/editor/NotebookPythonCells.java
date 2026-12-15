package org.openkaryon.karyoforge.notebook.editor;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.projectRoots.ProjectJdkTable;
import com.intellij.openapi.projectRoots.Sdk;
import com.intellij.openapi.roots.ModuleRootEvent;
import com.intellij.openapi.roots.ModuleRootListener;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.jetbrains.python.console.PydevConsoleRunner;
import com.jetbrains.python.psi.impl.PythonLanguageLevelPusher;
import com.jetbrains.python.sdk.PythonSdkType;
import com.jetbrains.python.sdk.PythonSdkUtil;
import org.jetbrains.annotations.NotNull;
import org.openkaryon.karyoforge.notebook.runtime.NotebookRuntimePanel;

import java.util.Objects;

/** Resolve cached SDKs only. A Jupyter helper executable is not necessarily the kernel interpreter. */
final class NotebookPythonCells implements Disposable {
    private final Project project;
    private final VirtualFile file;
    private final NotebookRuntimePanel runtime;
    private final Runnable rebuild;
    private Disposable roots;
    private Sdk selected;
    private Sdk unavailable;
    private String version;
    private boolean disposed;
    private boolean scheduled;
    private boolean rootsChanged;

    NotebookPythonCells(Project project, VirtualFile file, NotebookRuntimePanel runtime, Runnable rebuild) {
        this.project = project;
        this.file = file;
        this.runtime = runtime;
        this.rebuild = rebuild;
        project.getMessageBus().connect(this).subscribe(com.intellij.ProjectTopics.PROJECT_ROOTS, new ModuleRootListener() {
            @Override public void rootsChanged(@NotNull ModuleRootEvent event) { schedule(false); }
        });
        ApplicationManager.getApplication().getMessageBus().connect(this).subscribe(ProjectJdkTable.JDK_TABLE_TOPIC,
                new ProjectJdkTable.Listener() {
                    @Override public void jdkAdded(@NotNull Sdk sdk) { schedule(false); }
                    @Override public void jdkRemoved(@NotNull Sdk sdk) { schedule(false); }
                    @Override public void jdkNameChanged(@NotNull Sdk sdk, @NotNull String previous) { schedule(false); }
                });
    }

    private Sdk resolve() {
        if (runtime.serverSelected() || !runtime.selectedKernel().name().isEmpty()) return null;
        var interpreter = runtime.interpreter();
        if (!interpreter.available()) return null;
        for (var sdk : ProjectJdkTable.getInstance().getAllJdks()) {
            if (PythonSdkUtil.isDisposed(sdk) || !PythonSdkUtil.isPythonSdk(sdk) || PythonSdkUtil.isRemote(sdk)) continue;
            if (com.intellij.openapi.util.io.FileUtil.pathsEqual(sdk.getHomePath(), interpreter.executable().toString())) return sdk;
        }
        return null;
    }

    void select() {
        var sdk = resolve();
        version = sdk == null ? null : sdk.getVersionString();
        if (selected == sdk) return;
        if (roots != null) {
            Disposer.dispose(roots);
            roots = null;
        }
        selected = sdk;
        if (sdk != null) {
            roots = Disposer.newDisposable("Notebook SDK roots");
            Disposer.register(this, roots);
            sdk.getRootProvider().addRootSetChangedListener(provider -> schedule(true), roots);
        }
    }

    private void schedule(boolean invalidate) {
        if (disposed) return;
        rootsChanged |= invalidate;
        if (scheduled) return;
        scheduled = true;
        ApplicationManager.getApplication().invokeLater(() -> {
            scheduled = false;
            if (disposed || project.isDisposed() || !file.isValid()) return;
            boolean invalidateRoots = rootsChanged;
            rootsChanged = false;
            runtime.refreshSelection();
            var sdk = resolve();
            if (invalidateRoots || sdk != selected || !Objects.equals(version, sdk == null ? null : sdk.getVersionString())) {
                rebuild.run();
            }
        });
    }

    Document source(String text) {
        if (selected == null && unavailable == null) {
            // An unregistered empty SDK keeps fragment imports from using an unrelated local environment.
            unavailable = ProjectJdkTable.getInstance().createSdk("Notebook libraries unavailable", PythonSdkType.getInstance());
            if (unavailable instanceof Disposable disposable) Disposer.register(this, disposable);
        }
        var sdk = selected == null ? unavailable : selected;
        var psi = new NotebookPythonSource(project, file, text);
        psi.putCopyableUserData(PydevConsoleRunner.CONSOLE_SDK, sdk);
        PythonLanguageLevelPusher.specifyFileLanguageLevel(psi.getViewProvider().getVirtualFile(),
                version == null ? com.jetbrains.python.psi.LanguageLevel.getDefault()
                        : com.jetbrains.python.sdk.flavors.PythonSdkFlavor.getLanguageLevelFromVersionStringStatic(version));
        return Objects.requireNonNull(PsiDocumentManager.getInstance(project).getDocument(psi));
    }

    @Override public void dispose() { disposed = true; }
}
