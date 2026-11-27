package org.openkaryon.karyoforge.remote;

import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessListener;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.project.Project;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service(Service.Level.PROJECT)
public final class SshProcessLifetime implements Disposable {
    private final Set<ManagedSshProcessHandler> handlers = ConcurrentHashMap.newKeySet();
    private volatile boolean disposed;

    public static SshProcessLifetime getInstance(Project project) { return project.getService(SshProcessLifetime.class); }

    public void own(ManagedSshProcessHandler handler) {
        handler.addProcessListener(new ProcessListener() {
            @Override public void processTerminated(ProcessEvent event) { handlers.remove(handler); }
        });
        handlers.add(handler);
        if (handler.isProcessTerminated()) handlers.remove(handler);
        if (disposed) handler.requestCancellation();
    }

    @Override public void dispose() {
        disposed = true;
        for (var handler : handlers) handler.requestCancellation();
        handlers.clear();
    }
}
