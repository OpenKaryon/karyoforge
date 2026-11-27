package org.openkaryon.karyoforge.run;

import com.intellij.execution.ExecutionListener;
import com.intellij.execution.ExecutionManager;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.process.CapturingProcessAdapter;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.execution.runners.ExecutionEnvironmentBuilder;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

abstract class ScriptRunTestCase extends BasePlatformTestCase {
    @Override
    protected TempDirTestFixture createTempDirTestFixture() {
        return new TempDirTestFixtureImpl();
    }

    protected Path work() {
        return Path.of(myFixture.getTempDirFixture().getTempDirPath()).toAbsolutePath().normalize();
    }

    protected static Path javaExecutable() {
        return Path.of(System.getProperty("java.home"), "bin", SystemInfo.isWindows ? "java.exe" : "java");
    }

    protected OwnedExecution launch(ScriptRunConfiguration run) throws Exception {
        run.setBeforeRunTasks(List.of());
        var process = new AtomicReference<ProcessHandler>();
        var capture = new CapturingProcessAdapter();
        getProject().getMessageBus().connect(getTestRootDisposable()).subscribe(ExecutionManager.EXECUTION_TOPIC,
                new ExecutionListener() {
                    @Override
                    public void processStarted(String executorId, ExecutionEnvironment environment, ProcessHandler handler) {
                        if (environment.getRunProfile() == run) {
                            handler.addProcessListener(capture);
                            process.set(handler);
                        }
                    }
                });
        var environment = ExecutionEnvironmentBuilder.create(DefaultRunExecutor.getRunExecutorInstance(), run).build();
        environment.getRunner().execute(environment);
        PlatformTestUtil.waitWithEventsDispatching("The registered pipeline runner publishes its process",
                () -> process.get() != null, 25);
        return new OwnedExecution(process.get(), capture);
    }

    protected record OwnedExecution(ProcessHandler process, CapturingProcessAdapter capture) implements AutoCloseable {
        @Override
        public void close() {
            if (!process.isProcessTerminated()) process.destroyProcess();
        }
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            for (var descriptor : ExecutionManager.getInstance(getProject()).getContentManager().getAllDescriptors()) {
                var handler = descriptor.getProcessHandler();
                if (handler != null && !handler.isProcessTerminated()) handler.destroyProcess();
                Disposer.dispose(descriptor);
            }
        } finally {
            super.tearDown();
        }
    }
}
