package org.openkaryon.karyoforge.qa;

import com.intellij.execution.ExecutionListener;
import com.intellij.execution.ExecutionManager;
import com.intellij.execution.configurations.RunConfiguration;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.lineMarker.ExecutorAction;
import com.intellij.execution.lineMarker.RunLineMarkerContributor;
import com.intellij.execution.process.CapturingProcessAdapter;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.execution.runners.ExecutionEnvironmentBuilder;
import com.intellij.execution.runners.ProgramRunner;
import com.intellij.execution.ui.RunContentManager;
import com.intellij.execution.ui.RunContentDescriptor;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ModuleRootModificationUtil;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess;
import com.intellij.psi.PsiElement;
import com.intellij.testFramework.IndexingTestUtil;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.TempDirTestFixture;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static junit.framework.TestCase.*;

/** Exercises registered gutter contributors and the ordinary native Run executor. */
final class NativeTestPlaySupport {
    private NativeTestPlaySupport() {}

    /** Establish a real physical content/source root before any PSI file or native context is created. */
    static PhysicalSourceRoot physicalSourceRoot(Module module, Disposable disposable, TempDirTestFixture fixture) throws Exception {
        VirtualFile root = fixture.findOrCreateDir("selected-source");
        assertTrue("The fixture must use a physical local source directory", root.isDirectory() && root.isInLocalFileSystem());
        VfsRootAccess.allowRootAccess(disposable, root.getPath());
        ModuleRootModificationUtil.updateModel(module, model -> {
            assertFalse("The owned content root must be newly registered for this fixture",
                    Arrays.stream(model.getContentEntries()).anyMatch(entry -> root.getUrl().equals(entry.getUrl())));
            model.addContentEntry(root).addSourceFolder(root, true);
        });
        var ownedRoot = new PhysicalSourceRoot(module, root);
        try {
            IndexingTestUtil.waitUntilIndexesAreReady(module.getProject());
            ProjectFileIndex index = ProjectFileIndex.getInstance(module.getProject());
            assertSame("The physical source root must be indexed by its actual module", module, index.getModuleForFile(root));
            assertTrue("The physical fixture must be a source root", index.isInSource(root));
            assertFalse("The physical fixture must not be excluded", index.isExcluded(root));
            return ownedRoot;
        } catch (Throwable failure) {
            ownedRoot.close();
            throw failure;
        }
    }

    static void assertPhysicalModuleFile(Module module, PsiElement element) {
        var file = element.getContainingFile();
        assertNotNull("The selected element must have a containing file", file);
        assertTrue("The selected test must have physical PSI", file.isPhysical());
        var virtualFile = file.getVirtualFile();
        assertNotNull("The selected test must have a real virtual file", virtualFile);
        ProjectFileIndex index = ProjectFileIndex.getInstance(module.getProject());
        assertFalse("The selected test must not be an excluded file", index.isExcluded(virtualFile));
        assertFalse("The selected test must not be ignored by the project index", index.isUnderIgnored(virtualFile));
        assertSame("The selected test must belong to the physical module in ProjectFileIndex", module, index.getModuleForFile(virtualFile));
        assertTrue("The selected test must be inside module source content", index.isInSource(virtualFile));
    }

    static final class PhysicalSourceRoot implements AutoCloseable {
        private final Module module;
        private final VirtualFile root;
        private boolean closed;

        private PhysicalSourceRoot(Module module, VirtualFile root) { this.module = module; this.root = root; }

        @Override public void close() {
            if (closed || module.isDisposed()) return;
            closed = true;
            ModuleRootModificationUtil.updateModel(module, model -> {
                for (var entry : model.getContentEntries()) {
                    if (root.getUrl().equals(entry.getUrl())) model.removeContentEntry(entry);
                }
            });
            IndexingTestUtil.waitUntilIndexesAreReady(module.getProject());
        }
    }

    static void assertRegisteredRunMarker(PsiElement nameIdentifier, Class<? extends RunLineMarkerContributor> type) {
        var contributor = RunLineMarkerContributor.EXTENSION.allForLanguage(nameIdentifier.getLanguage()).stream()
                .filter(type::isInstance).findFirst().orElse(null);
        assertNotNull("The pinned plugin must register its native test gutter contributor", contributor);
        var marker = contributor.getInfo(nameIdentifier);
        assertNotNull("A single test method must offer a gutter Play action", marker);
        assertTrue("The gutter must expose the real Run executor", Arrays.stream(marker.actions).anyMatch(action ->
                action instanceof ExecutorAction executorAction
                        && DefaultRunExecutor.EXECUTOR_ID.equals(executorAction.getExecutor().getId())));
    }

    static Map<String, String> childEnvironment() {
        // An allowlist is intentional: credentials from the IDE/test worker never enter fixture children.
        Map<String, String> environment = new LinkedHashMap<>();
        for (String name : List.of("SystemRoot", "WINDIR", "TEMP", "TMP", "PATH", "PATHEXT")) {
            String value = System.getenv(name);
            if (value != null) environment.put(name, value);
        }
        environment.put("PYTHONNOUSERSITE", "1");
        environment.put("PYTEST_DISABLE_PLUGIN_AUTOLOAD", "1");
        return environment;
    }

    static ProcessOutput execute(Project project, Disposable disposable, RunConfiguration configuration) throws Exception {
        var executor = DefaultRunExecutor.getRunExecutorInstance();
        var environment = ExecutionEnvironmentBuilder.create(executor, configuration).build();
        var runner = ProgramRunner.getRunner(executor.getId(), configuration);
        assertNotNull("The native Run executor must have a runner for this test configuration", runner);
        var handlerReference = new AtomicReference<ProcessHandler>();
        var descriptorReference = new AtomicReference<RunContentDescriptor>();
        var capture = new CapturingProcessAdapter();
        // In unit mode the native runner can create a console without attaching a visible Run tab.
        // Capture its descriptor through the runner's public callback, so cleanup also owns that console.
        environment.setCallback(descriptor -> descriptorReference.set(descriptor));
        project.getMessageBus().connect(disposable).subscribe(ExecutionManager.EXECUTION_TOPIC, new ExecutionListener() {
            private void attach(ExecutionEnvironment started, ProcessHandler handler) {
                if (started == environment && handlerReference.compareAndSet(null, handler)) handler.addProcessListener(capture);
            }
            @Override public void processStarting(String executorId, ExecutionEnvironment started, ProcessHandler handler) { attach(started, handler); }
            @Override public void processStarted(String executorId, ExecutionEnvironment started, ProcessHandler handler) { attach(started, handler); }
        });
        try {
            runner.execute(environment);
            PlatformTestUtil.waitWithEventsDispatching("The native selected-test process must start", () -> handlerReference.get() != null, 30);
            var handler = handlerReference.get();
            PlatformTestUtil.waitWithEventsDispatching("The native runner must create its owned run descriptor", () -> descriptorReference.get() != null, 30);
            assertSame("The native descriptor must own the selected test process", handler, descriptorReference.get().getProcessHandler());
            PlatformTestUtil.waitWithEventsDispatching("The selected test must finish", handler::isProcessTerminated, 45);
            assertEquals("The selected passing test must return zero; " + failureSummary(capture.getOutput()), Integer.valueOf(0), handler.getExitCode());
            return capture.getOutput();
        } finally {
            var handler = handlerReference.get();
            if (handler != null && !handler.isProcessTerminated()) {
                handler.destroyProcess();
                PlatformTestUtil.waitWithEventsDispatching("The owned test process must stop", handler::isProcessTerminated, 20);
            }
            var contents = RunContentManager.getInstance(project);
            var ownedDescriptors = new java.util.LinkedHashSet<RunContentDescriptor>();
            if (descriptorReference.get() != null) ownedDescriptors.add(descriptorReference.get());
            for (var descriptor : contents.getAllDescriptors()) {
                if ((handler != null && descriptor.getProcessHandler() == handler) ||
                        (environment.getExecutionId() > 0 && descriptor.getExecutionId() == environment.getExecutionId()))
                    ownedDescriptors.add(descriptor);
            }
            for (var descriptor : ownedDescriptors) {
                var console = descriptor.getExecutionConsole();
                // Remove through the manager first: UI Content owns resources beyond the descriptor itself.
                contents.removeRunContent(executor, descriptor);
                // Disposer disposal is idempotent; also cover a console that a custom runner did not parent.
                Disposer.dispose(descriptor);
                if (console != null) Disposer.dispose(console);
            }
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        }
    }

    static void assertOnlySelectedTestRan(ProcessOutput output, String selectedName, String neighbourName, Path pidFile, Path neighbourFile) throws Exception {
        String stdout = output.getStdout();
        var starts = stdout.lines().filter(line -> line.contains("##teamcity[testStarted ")).toList();
        var finishes = stdout.lines().filter(line -> line.contains("##teamcity[testFinished ")).toList();
        assertEquals("Exactly one testStarted event is required", 1, starts.size());
        assertEquals("Exactly one testFinished event is required", 1, finishes.size());
        assertTrue("The started test must be the selected method", starts.getFirst().contains(selectedName));
        assertTrue("The finished test must be the selected method", finishes.getFirst().contains(selectedName));
        assertFalse("The failing neighbour must never run", stdout.contains("##teamcity[testFailed") || stdout.lines()
                .anyMatch(line -> line.contains("##teamcity[testStarted ") && line.contains(neighbourName)));
        assertFalse("The neighbour must have no observable side effect", Files.exists(neighbourFile));
        assertTrue("The selected fixture must write its own PID", Files.isRegularFile(pidFile));
        long pid = Long.parseLong(Files.readString(pidFile).trim());
        assertFalse("The selected-test child PID must have exited", ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));
    }
    private static String failureSummary(ProcessOutput output) {
        String text = output.getStderr() + "\n" + output.getStdout();
        var missing = java.util.regex.Pattern.compile("(?:ClassNotFoundException|NoClassDefFoundError)[^:\\r\\n]*:\\s*([A-Za-z0-9_.$/]+)").matcher(text);
        var classes = new java.util.LinkedHashSet<String>();
        while (missing.find() && classes.size() < 8) classes.add(missing.group(1));
        // Only fixture failure classes and fixed counts: never return a process command, raw output or environment.
        return "stdoutChars=" + output.getStdout().length() + "; stderrChars=" + output.getStderr().length()
                + "; missingClasses=" + classes + "; junitVersionRejected=" + text.contains("JUnit version")
                + "; testFailedEvents=" + text.lines().filter(line -> line.contains("##teamcity[testFailed")).count();
    }
}
