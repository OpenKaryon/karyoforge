package org.openkaryon.karyoforge.remote;

import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessListener;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.project.Project;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service(Service.Level.PROJECT)
public final class RemoteProcessLifetime implements Disposable {
    private final Map<ProcessHandler, Runnable> handlers = new ConcurrentHashMap<>();
    private volatile boolean disposed;

    public static RemoteProcessLifetime getInstance(Project project) { return project.getService(RemoteProcessLifetime.class); }

    public void own(ProcessHandler handler, Runnable cancellation) {
        handler.addProcessListener(new ProcessListener() {
            @Override public void processTerminated(ProcessEvent event) { handlers.remove(handler); }
        });
        handlers.put(handler, cancellation);
        if (handler.isProcessTerminated()) handlers.remove(handler);
        if (disposed) cancellation.run();
    }

    @Override public void dispose() {
        disposed = true;
        for (var cancellation : handlers.values()) cancellation.run();
        handlers.clear();
    }
}
