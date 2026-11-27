package org.openkaryon.karyoforge.run;

import com.google.gson.JsonParser;
import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.CapturingProcessHandler;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.intellij.util.execution.ParametersListUtil;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

abstract class ContainerRuntimeTestCase extends ScriptRunTestCase {
    protected abstract String engineKind();

    public void testActualContainerMountVariablesArgumentsOutputAndExitStatus() throws Exception {
        Files.writeString(work().resolve("input.txt"), "biology-data");
        Files.writeString(work().resolve("probe.py"), """
                import json, os, sys, time
                from pathlib import Path
                time.sleep(0.5)
                assert Path.cwd() == Path("/workspace")
                assert Path("input.txt").read_text() == "biology-data"
                assert sys.argv[1:] == ["two words", "", "literal;$()"]
                assert os.environ["OPENKARYON_RUN_VALUE"] == "explicit container value;$()"
                Path("container-result.txt").write_text("owned actual container")
                print("owned container stdout", flush=True)
                print("owned container stderr", file=sys.stderr, flush=True)
                sys.exit(7)
                """);
        var run = configuration("probe.py");
        run.getOptions().setArguments("\"two words\" \"\" \"literal;$()\"");
        run.getOptions().getEnvironment().put("OPENKARYON_RUN_VALUE", "explicit container value;$()");
        run.checkConfiguration();
        try (var execution = launch(run)) {
            String name = execution.process().getUserData(OwnedContainerProcessHandler.CONTAINER_NAME);
            try {
                PlatformTestUtil.waitWithEventsDispatching("The actual scientific container exits", execution.process()::isProcessTerminated, 45);
                var output = execution.capture().getOutput();
                assertEquals(output.getStdout() + output.getStderr(), 7, execution.process().getExitCode().intValue());
                assertTrue(output.getStdout(), output.getStdout().contains("owned container stdout"));
                assertTrue(output.getStderr(), output.getStderr().contains("owned container stderr"));
                assertEquals("owned actual container", Files.readString(work().resolve("container-result.txt")));
                awaitCleanup(execution);
                assertAbsent(name);
            } finally { finish(execution, name); }
        }
    }

    public void testStopRemovesItsContainerAndPreservesAnotherOwnedFixture() throws Exception {
        String unrelated = "karyoforge-independent-" + UUID.randomUUID();
        String control = UUID.randomUUID().toString();
        String label = "org.openkaryon.karyoforge.test";
        ProcessOutput started = engine("run", "--detach", "--rm", "--pull=never", "--network=none", "--name", unrelated,
                "--label", label + "=" + control, "--entrypoint", "python", image(), "-c", "import time;time.sleep(600)");
        assertEquals(started.getStderr(), 0, started.getExitCode());
        try {
            Files.writeString(work().resolve("long.py"), "import time\ntime.sleep(0.5)\nprint('owned container ready',flush=True)\ntime.sleep(600)\n");
            try (var execution = launch(configuration("long.py"))) {
                String name = execution.process().getUserData(OwnedContainerProcessHandler.CONTAINER_NAME);
                try {
                    PlatformTestUtil.waitWithEventsDispatching("The actual container reports readiness",
                            () -> execution.capture().getOutput().getStdout().contains("owned container ready") || execution.process().isProcessTerminated(), 45);
                    assertTrue(execution.capture().getOutput().getStderr(), execution.capture().getOutput().getStdout().contains("owned container ready"));
                    execution.process().destroyProcess();
                    PlatformTestUtil.waitWithEventsDispatching("Stop terminates the native container CLI", execution.process()::isProcessTerminated, 25);
                    awaitCleanup(execution);
                    assertAbsent(name);
                    var remaining = engine("inspect", "--format", "{{.State.Running}}", unrelated);
                    assertEquals(remaining.getStderr(), 0, remaining.getExitCode());
                    assertEquals("true", remaining.getStdout().trim());
                } finally { finish(execution, name); }
            }
        } finally { removeFixture(unrelated, control, label); }
    }

    public void testImmediateStopHandlesDaemonCreationRaces() throws Exception {
        Files.writeString(work().resolve("race.py"), "import time\ntime.sleep(600)\n");
        try (var execution = launch(configuration("race.py"))) {
            String name = execution.process().getUserData(OwnedContainerProcessHandler.CONTAINER_NAME);
            try {
                execution.process().destroyProcess();
                PlatformTestUtil.waitWithEventsDispatching("Immediate Stop terminates the owned native CLI", execution.process()::isProcessTerminated, 25);
                awaitCleanup(execution);
                assertAbsent(name);
            } finally { finish(execution, name); }
        }
    }

    public void testImageVenvIsUsedAndTheImageEntrypointIsReplaced() throws Exception {
        String fixture = "karyoforge-env-fixture-" + UUID.randomUUID();
        String token = UUID.randomUUID().toString();
        String label = "org.openkaryon.karyoforge.test";
        String ownedImage = "karyoforge-run-fixture:" + UUID.randomUUID();
        boolean commitAttempted = false;
        try {
            var created = engine("create", "--pull=never", "--network=none", "--name", fixture, "--label", label + "=" + token,
                    "--entrypoint", "python", image(), "-m", "venv", "--without-pip", "/opt/owned-venv");
            assertEquals(created.getStderr(), 0, created.getExitCode());
            var initialized = engine("start", "--attach", fixture);
            assertEquals(initialized.getStderr(), 0, initialized.getExitCode());
            commitAttempted = true;
            var committed = engine("commit", "--change", "ENTRYPOINT [\"/bin/sh\",\"-c\",\"exit 91\"]",
                    "--change", "LABEL " + label + "=" + token, fixture, ownedImage);
            assertEquals(committed.getStderr(), 0, committed.getExitCode());
            Files.writeString(work().resolve("venv.py"), """
                    import os, sys, time
                    from pathlib import Path
                    time.sleep(0.5)
                    assert sys.prefix == "/opt/owned-venv" and sys.prefix != sys.base_prefix
                    assert os.environ["VIRTUAL_ENV"] == "/opt/owned-venv"
                    assert os.environ["PATH"].split(os.pathsep)[0] == "/opt/owned-venv/bin"
                    assert sys.argv[1:] == ["two words", ""]
                    Path("container-venv-result.txt").write_text("owned Linux venv")
                    print("owned image venv", flush=True)
                    """);
            var run = configuration("venv.py");
            run.getOptions().setContainerImage(ownedImage);
            run.getOptions().setEnvironmentKind("VENV");
            run.getOptions().setEnvironmentPrefix("/opt/owned-venv");
            run.getOptions().setArguments("\"two words\" \"\"");
            try (var execution = launch(run)) {
                String name = execution.process().getUserData(OwnedContainerProcessHandler.CONTAINER_NAME);
                try {
                    PlatformTestUtil.waitWithEventsDispatching("The image venv script exits", execution.process()::isProcessTerminated, 45);
                    assertEquals(execution.capture().getOutput().getStderr(), 0, execution.process().getExitCode().intValue());
                    assertEquals("owned Linux venv", Files.readString(work().resolve("container-venv-result.txt")));
                    assertTrue(execution.capture().getOutput().getStdout().contains("owned image venv"));
                } finally { finish(execution, name); }
            }
        } finally {
            removeFixture(fixture, token, label);
            if (commitAttempted) {
                var inspected = engine("image", "inspect", "--format", "{{ index .Config.Labels \"" + label + "\" }}", ownedImage);
                if (inspected.getExitCode() == 0) {
                    assertEquals(token, inspected.getStdout().trim());
                    var removed = engine("image", "rm", ownedImage);
                    assertEquals(removed.getStderr(), 0, removed.getExitCode());
                } else {
                    assertTrue(inspected.getStderr(), inspected.getStderr().contains("No such image: " + ownedImage) ||
                            inspected.getStderr().contains("image not known"));
                }
            }
        }
    }

    protected ShellRunConfiguration configuration(String script) {
        var type = ConfigurationTypeUtil.findConfigurationType(ShellRunType.class);
        var run = (ShellRunConfiguration) RunManager.getInstance(getProject())
                .createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
        var options = run.getOptions();
        options.setCommand("python -u -B");
        options.setScript(script);
        options.setWorkingDirectory(work().toString());
        options.setRunTarget(engineKind().toUpperCase(java.util.Locale.ROOT));
        options.setContainerRuntime(manager());
        options.setContainerImage(image());
        return run;
    }

    protected String manager() { return System.getProperty("karyoforge.container." + engineKind() + ".command"); }
    protected String image() { return System.getProperty("karyoforge.container." + engineKind() + ".image"); }

    protected ProcessOutput engine(String... arguments) throws Exception {
        var command = new ArrayList<>(ParametersListUtil.parse(manager()));
        command.addAll(List.of(arguments));
        return AppExecutorUtil.getAppExecutorService().submit(() ->
                new CapturingProcessHandler(new GeneralCommandLine(command)).runProcess(30_000)).get(35, TimeUnit.SECONDS);
    }

    protected void awaitCleanup(OwnedExecution execution) {
        var cleanup = execution.process().getUserData(OwnedContainerProcessHandler.CONTAINER_CLEANUP);
        assertNotNull(cleanup);
        PlatformTestUtil.waitForFuture(cleanup, 35_000);
        assertFalse(execution.capture().getOutput().getStderr(), cleanup.isCompletedExceptionally());
    }

    protected void assertAbsent(String name) throws Exception {
        var output = engine("inspect", name);
        assertTrue(output.getStdout() + output.getStderr(),
                OwnedContainerEngine.INSTANCE.absent(new EngineResult(output.getExitCode(), output.isTimeout(), 0, output.getStdout(), output.getStderr()), name));
    }

    private void finish(OwnedExecution execution, String name) throws Exception {
        try {
            if (!execution.process().isProcessTerminated()) execution.process().destroyProcess();
            PlatformTestUtil.waitWithEventsDispatching("The exact native fixture CLI is reaped", execution.process()::isProcessTerminated, 25);
            awaitCleanup(execution);
        } finally {
            removeFixture(name, name.substring("karyoforge-".length()), ScriptRunTarget.OWNER_LABEL);
        }
    }

    protected void removeFixture(String name, String expected, String label) throws Exception {
        var inspected = engine("inspect", "--format", "{{ index .Config.Labels \"" + label + "\" }}", name);
        if (OwnedContainerEngine.INSTANCE.absent(new EngineResult(inspected.getExitCode(), inspected.isTimeout(), 0, inspected.getStdout(), inspected.getStderr()), name)) return;
        assertEquals(inspected.getStderr(), 0, inspected.getExitCode());
        assertEquals("Fixture cleanup refuses a different owner", expected, inspected.getStdout().trim());
        var removed = engine("rm", "--force", name);
        assertFalse("Fixture removal timed out for " + name + ": " + removed.getStderr(), removed.isTimeout());
        assertTrue("Fixture removal failed for " + name + ": " + removed.getStdout() + removed.getStderr(), removed.getExitCode() == 0 ||
                OwnedContainerEngine.INSTANCE.absent(new EngineResult(removed.getExitCode(), removed.isTimeout(), 0, removed.getStdout(), removed.getStderr()), name));
    }
}
