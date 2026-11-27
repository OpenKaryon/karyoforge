package org.openkaryon.karyoforge.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.testFramework.PlatformTestUtil;
import org.openkaryon.karyoforge.remote.ManagedSshProcessHandler;
import org.openkaryon.karyoforge.remote.RemoteHosts;
import org.openkaryon.karyoforge.remote.SshFixtureSupport;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.util.List;

public final class SshRuntimeIntegrationTest extends ScriptRunTestCase {
    private RemoteHosts.Snapshot original;

    @Override protected void setUp() throws Exception {
        super.setUp();
        original = RemoteHosts.getInstance().getState();
    }

    @Override protected void tearDown() throws Exception {
        try { RemoteHosts.getInstance().loadState(original); }
        finally { super.tearDown(); }
    }

    public void testRegisteredRunnerDeliversRemotePathsLiteralArgumentsAndEnvironment() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            String program = """
                    import os,sys,time
                    from pathlib import Path
                    time.sleep(0.5)
                    assert sys.argv[1:]==['two words','','literal;$()']
                    assert os.environ['OPENKARYON_RUN_VALUE']=='explicit remote value'
                    assert os.environ['PATH']=='/usr/bin:/bin'
                    Path('native-result.txt').write_text('owned native SSH result')
                    print('native SSH stdout',flush=True)
                    print('native SSH stderr',file=sys.stderr,flush=True)
                    sys.exit(7)
                    """;
            var run = configuration(fixture, program);
            run.getOptions().setArguments("\"two words\" \"\" \"literal;$()\"");
            run.getOptions().getEnvironment().put("OPENKARYON_RUN_VALUE", "explicit remote value");
            run.checkConfiguration();
            try (var execution = launch(run)) {
                fixture.track(execution.process());
                PlatformTestUtil.waitWithEventsDispatching("The registered SSH runner exits",
                        execution.process()::isProcessTerminated, 35);
                assertEquals(execution.capture().getOutput().getStderr(), 7, execution.process().getExitCode().intValue());
                assertTrue(execution.capture().getOutput().getStdout().contains("native SSH stdout"));
                assertTrue(execution.capture().getOutput().getStderr().contains("native SSH stderr"));
                assertEquals("owned native SSH result", fixture.read("native-result.txt"));
                assertEquals(Boolean.TRUE, execution.process().getUserData(ManagedSshProcessHandler.REMOTE_CLEANUP).get());
            }
        }
    }

    public void testInstalledRemoteVenvUsesRemotePathWithoutTheWindowsEnvironment() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            fixture.python("import subprocess,sys;subprocess.run([sys.executable,'-m','venv','--copies','--without-pip','environment'],check=True)")
                    .requireSuccess("Prepare an explicitly installed remote venv");
            var run = configuration(fixture, """
                    import os,sys,time
                    from pathlib import Path
                    time.sleep(0.5)
                    assert Path(sys.prefix).resolve()==Path(os.environ['VIRTUAL_ENV']).resolve()
                    assert os.environ['PATH']==os.environ['VIRTUAL_ENV']+'/bin:/usr/bin:/bin'
                    Path('venv-result.txt').write_text(os.environ['VIRTUAL_ENV'])
                    """);
            run.getOptions().setEnvironmentKind("VENV");
            run.getOptions().setEnvironmentPrefix("environment");
            try (var execution = launch(run)) {
                fixture.track(execution.process());
                PlatformTestUtil.waitWithEventsDispatching("The selected remote venv exits",
                        execution.process()::isProcessTerminated, 35);
                assertEquals(execution.capture().getOutput().getStderr(), 0, execution.process().getExitCode().intValue());
                assertEquals(fixture.directory() + "/environment", fixture.read("venv-result.txt"));
            }
        }
    }

    public void testNativeStopKeepsTheOriginalHostAfterSavedProfileChanges() throws Exception {
        try (var fixture = new SshFixtureSupport()) {
            var run = configuration(fixture, """
                    import time
                    time.sleep(0.5)
                    print('owned native SSH ready',flush=True)
                    time.sleep(120)
                    """);
            try (var execution = launch(run)) {
                fixture.track(execution.process());
                PlatformTestUtil.waitWithEventsDispatching("The owned native SSH program is ready",
                        () -> execution.capture().getOutput().getStdout().contains("owned native SSH ready")
                                || execution.process().isProcessTerminated(), 25);
                assertFalse(execution.capture().getOutput().getStderr(), execution.process().isProcessTerminated());
                try (var unused = new ServerSocket(0)) {
                    var state = RemoteHosts.getInstance().getState();
                    var entry = state.entries.stream().filter(e -> e.id.equals(fixture.profile().id().toString())).findFirst().orElseThrow();
                    entry.port = unused.getLocalPort();
                    entry.workingDirectory = "/must-not-be-used";
                    RemoteHosts.getInstance().loadState(state);
                    execution.process().destroyProcess();
                    PlatformTestUtil.waitWithEventsDispatching("Stop cancels the original SSH destination",
                            execution.process()::isProcessTerminated, 35);
                    assertEquals(execution.capture().getOutput().getStderr(), 130, execution.process().getExitCode().intValue());
                    assertEquals(Boolean.TRUE, execution.process().getUserData(ManagedSshProcessHandler.REMOTE_CLEANUP).get());
                }
            }
        }
    }

    private ShellRunConfiguration configuration(SshFixtureSupport fixture, String program) throws Exception {
        Files.writeString(work().resolve("native-probe.py"), program);
        fixture.write("native-probe.py", program);
        var profile = fixture.profile();
        var state = RemoteHosts.getInstance().getState();
        var entry = new RemoteHosts.Entry();
        entry.id = profile.id().toString(); entry.name = profile.name(); entry.host = profile.host(); entry.port = profile.port();
        entry.user = profile.user(); entry.executable = profile.executable(); entry.identity = profile.identity().toString();
        entry.knownHosts = profile.knownHosts().toString(); entry.workingDirectory = profile.workingDirectory();
        state.entries.add(entry);
        RemoteHosts.getInstance().loadState(state);
        var factory = ConfigurationTypeUtil.findConfigurationType(ShellRunType.class).getConfigurationFactories()[0];
        var run = (ShellRunConfiguration) RunManager.getInstance(getProject()).createConfiguration(getName(), factory).getConfiguration();
        run.getOptions().setRunTarget("SSH");
        run.getOptions().setRemoteProfileId(profile.id().toString());
        run.getOptions().setWorkingDirectory(work().toString());
        run.getOptions().setCommand("python3");
        run.getOptions().setScript("native-probe.py");
        run.getOptions().setInheritEnvironment(false);
        return run;
    }
}
