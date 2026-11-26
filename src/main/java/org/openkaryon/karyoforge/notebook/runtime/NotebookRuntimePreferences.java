package org.openkaryon.karyoforge.notebook.runtime;

import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.components.StoragePathMacros;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.TreeMap;

/** Per-file local choices belong to the workspace, never portable notebook metadata. */
@Service(Service.Level.PROJECT)
@State(name = "org.openkaryon.karyoforge.notebook.runtime", storages = @Storage(StoragePathMacros.WORKSPACE_FILE))
public final class NotebookRuntimePreferences implements PersistentStateComponent<NotebookRuntimePreferences.Snapshot> {
    public static final String NONE = "<none>";
    private final Map<String, String> paths = new TreeMap<>();
    private final Map<String, NotebookKernelSpec> kernels = new TreeMap<>();
    private final Map<String, String> serverUrls = new TreeMap<>();

    /** Null follows the owning module; NONE explicitly disables execution. */
    public synchronized String selection(String url) { return paths.get(url); }

    public synchronized void select(String url, String path) {
        if (path == null) paths.remove(url);
        else paths.put(url, path);
    }

    public synchronized NotebookKernelSpec selectedKernel(String url) {
        return kernels.getOrDefault(url, NotebookKernelSpec.EXACT_PYTHON);
    }

    public synchronized void selectKernel(String url, NotebookKernelSpec spec) {
        if (spec.name().isEmpty()) kernels.remove(url);
        else if (NotebookKernelSpec.validName(spec.name())) kernels.put(url, spec);
    }

    public synchronized String serverUrl(String url) { return serverUrls.getOrDefault(url, ""); }

    public synchronized void selectServer(String url, String base) {
        if (base.isEmpty()) serverUrls.remove(url);
        else serverUrls.put(url, new JupyterConnection(base, "", null, null, null, null).base().toString());
    }

    @Override public synchronized @NotNull Snapshot getState() {
        var result = new Snapshot();
        result.paths.putAll(paths);
        result.serverUrls.putAll(serverUrls);
        kernels.forEach((url, spec) -> {
            var value = new StoredKernel();
            value.name = spec.name();
            value.display = spec.displayName();
            value.language = spec.language();
            result.kernels.put(url, value);
        });
        return result;
    }

    @Override public synchronized void loadState(@NotNull Snapshot state) {
        paths.clear();
        if (state.paths != null) state.paths.forEach((url, path) -> {
            if (url != null && path != null) paths.put(url, path);
        });
        serverUrls.clear();
        if (state.serverUrls != null) state.serverUrls.forEach((url, base) -> {
            if (url == null || base == null) return;
            try { selectServer(url, base); } catch (IllegalArgumentException invalid) { /* ignore invalid saved endpoints */ }
        });
        kernels.clear();
        if (state.kernels != null) state.kernels.forEach((url, value) -> {
            if (url == null || value == null || !NotebookKernelSpec.validName(value.name)) return;
            String display = safeLabel(value.display, 240, value.name);
            String language = safeLabel(value.language, 80, "");
            kernels.put(url, new NotebookKernelSpec(value.name, display, language));
        });
    }

    private static String safeLabel(String text, int limit, String fallback) {
        return text != null && text.codePointCount(0, text.length()) <= limit
                && text.codePoints().noneMatch(Character::isISOControl) ? text : fallback;
    }

    public static final class Snapshot {
        public Map<String, String> paths = new TreeMap<>();
        public Map<String, StoredKernel> kernels = new TreeMap<>();
        public Map<String, String> serverUrls = new TreeMap<>();
    }

    public static final class StoredKernel {
        public String name;
        public String display;
        public String language;
    }
}
