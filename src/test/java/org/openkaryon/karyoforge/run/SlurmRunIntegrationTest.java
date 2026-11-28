package org.openkaryon.karyoforge.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.testFramework.PlatformTestUtil;
import org.openkaryon.karyoforge.remote.RemoteHosts;
import org.openkaryon.karyoforge.remote.SlurmProcessHandler;
import org.openkaryon.karyoforge.remote.SshFixtureSupport;
import java.nio.file.Files;

public final class SlurmRunIntegrationTest extends ScriptRunTestCase {
    private RemoteHosts.Snapshot original;

    @Override protected void setUp() throws Exception {
        super.setUp();
        original = RemoteHosts.getInstance().getState();
    }

    @Override protected void tearDown() throws Exception {
        try { RemoteHosts.getInstance().loadState(original); }
        finally { super.tearDown(); }
    }

    public void testRegisteredScientificRunnerFollowsTheRealScheduledJob() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            var run = configuration(fixture, """
                    import sys
                    from pathlib import Path
                    Path('registered-result.txt').write_text('owned registered scheduler result')
                    print('registered Slurm stdout',flush=True)
                    print('registered Slurm stderr',file=sys.stderr,flush=True)
                    sys.exit(7)
                    """);
            run.checkConfiguration();
            try (var execution = launch(run)) {
                fixture.track(execution.process());
                assertTrue(execution.process() instanceof SlurmProcessHandler);
                PlatformTestUtil.waitWithEventsDispatching("The native runner follows the scheduled job to completion",
                        execution.process()::isProcessTerminated, 60);
                assertEquals(execution.capture().getOutput().getStderr(), 7, execution.process().getExitCode().intValue());
                assertTrue(execution.capture().getOutput().getStdout().contains("registered Slurm stdout"));
                assertTrue(execution.capture().getOutput().getStderr().contains("registered Slurm stderr"));
                assertEquals("owned registered scheduler result", fixture.read("registered-result.txt"));
                assertEquals(Boolean.TRUE, execution.process().getUserData(SlurmProcessHandler.REMOTE_TERMINAL).get());
            }
        }
    }

    public void testSelectedRemoteVenvRunsInsideTheActualBatchJob() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            fixture.python("import subprocess,sys;subprocess.run([sys.executable,'-m','venv','--copies','--without-pip','environment'],check=True)")
                    .requireSuccess("Prepare the existing remote venv");
            var run = configuration(fixture, """
                    import os,sys
                    from pathlib import Path
                    assert Path(sys.prefix).resolve()==Path(os.environ['VIRTUAL_ENV']).resolve()
                    assert os.environ['PATH']==os.environ['VIRTUAL_ENV']+'/bin:/usr/bin:/bin'
                    Path('scheduled-venv.txt').write_text(os.environ['VIRTUAL_ENV'])
                    """);
            run.getOptions().setEnvironmentKind("VENV");
            run.getOptions().setEnvironmentPrefix("environment");
            try (var execution = launch(run)) {
                fixture.track(execution.process());
                PlatformTestUtil.waitWithEventsDispatching("The scheduled venv execution ends",
                        execution.process()::isProcessTerminated, 60);
                assertEquals(execution.capture().getOutput().getStderr(), 0, execution.process().getExitCode().intValue());
                assertEquals(fixture.directory() + "/environment", fixture.read("scheduled-venv.txt"));
            }
        }
    }

    private ShellRunConfiguration configuration(SshFixtureSupport fixture, String source) throws Exception {
        Files.writeString(work().resolve("scheduled.py"), source);
        fixture.write("scheduled.py", source);
        var p = fixture.profile();
        var state = new RemoteHosts.Snapshot();
        var entry = new RemoteHosts.Entry();
        entry.id = p.id().toString(); entry.name = p.name(); entry.host = p.host(); entry.port = p.port(); entry.user = p.user();
        entry.executable = p.executable(); entry.identity = p.identity().toString(); entry.knownHosts = p.knownHosts().toString();
        entry.workingDirectory = p.workingDirectory();
        state.entries.add(entry);
        RemoteHosts.getInstance().loadState(state);
        var type = ConfigurationTypeUtil.findConfigurationType(ShellRunType.class);
        var run = (ShellRunConfiguration) RunManager.getInstance(getProject()).createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
        run.getOptions().setRunTarget("SLURM");
        run.getOptions().setRemoteProfileId(p.id().toString());
        run.getOptions().setWorkingDirectory(work().toString());
        run.getOptions().setCommand("python3 -u");
        run.getOptions().setScript("scheduled.py");
        run.getOptions().setInheritEnvironment(false);
        run.getOptions().setSlurmPartition("compute");
        run.getOptions().setSlurmTime("00:01:00");
        return run;
    }
}
