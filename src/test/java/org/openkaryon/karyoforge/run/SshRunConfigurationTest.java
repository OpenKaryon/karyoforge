package org.openkaryon.karyoforge.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationType;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.openapi.components.PathMacroManager;
import org.jdom.Element;
import org.openkaryon.karyoforge.remote.RemoteHostProfile;
import org.openkaryon.karyoforge.remote.RemoteHosts;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.UUID;

public final class SshRunConfigurationTest extends ScriptRunTestCase {
    private RemoteHosts.Snapshot original;
    private final UUID hostId = UUID.randomUUID();

    @Override protected void setUp() throws Exception {
        super.setUp();
        original = RemoteHosts.getInstance().getState();
        install(22, "/remote/study");
    }

    @Override protected void tearDown() throws Exception {
        try { RemoteHosts.getInstance().loadState(original); }
        finally { super.tearDown(); }
    }

    public void testAllScientificTypesPersistTheProfileAndDirectoryWithoutConnecting() throws Exception {
        try (var listener = new ServerSocket(0)) {
            listener.setSoTimeout(150);
            install(listener.getLocalPort(), "/remote/study");
            for (var type : types()) {
                var run = configuration(type);
                run.getOptions().setRemoteWorkingDirectory("/remote/quoted path's");
                run.checkConfiguration();
                var xml = new Element("configuration");
                run.writeExternal(xml);
                var restored = configuration(type);
                restored.readExternal(xml);
                assertEquals(run.getOptions(), restored.getOptions());
                var clone = (ScriptRunConfiguration) run.clone();
                clone.getOptions().setRemoteWorkingDirectory("/another");
                assertEquals("/remote/quoted path's", run.getOptions().getRemoteWorkingDirectory());
            }
            assertThrows(SocketTimeoutException.class, listener::accept);
        }
    }

    public void testMissingProfilesAndNonPosixOverridesFailBeforeExecution() {
        var run = configuration(types().getFirst());
        run.getOptions().setRemoteProfileId(UUID.randomUUID().toString());
        assertThrows(com.intellij.execution.configurations.RuntimeConfigurationError.class, run::checkConfiguration);
        run.getOptions().setRemoteProfileId(hostId.toString());
        run.getOptions().setRemoteWorkingDirectory("relative/path");
        assertThrows(com.intellij.execution.configurations.RuntimeConfigurationError.class, run::checkConfiguration);
    }

    public void testThePreparedPlanRetainsItsOriginalProfileAndRemoteDirectory() {
        var run = configuration(types().getFirst());
        var options = run.getOptions();
        var macros = PathMacroManager.getInstance(getProject());
        var context = SshRunTarget.INSTANCE.context(options, macros);
        install(2222, "/changed");
        var command = new GeneralCommandLine("python3").withParameters("/remote/study/main.py", "", "literal;$()")
                .withEnvironment("OWNED_VALUE", "explicit remote value")
                .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE);
        var plan = SshRunTarget.INSTANCE.wrap(command, options, work(), context).getSsh();
        assertNotNull(plan);
        assertEquals(22, plan.profile().port());
        assertEquals("/remote/study", plan.directory());
        assertTrue(plan.startRequest().command().getParametersList().getList().contains("BatchMode=yes"));
        assertTrue(plan.startRequest().command().getParametersList().getList().contains("StrictHostKeyChecking=yes"));
        assertFalse(plan.startRequest().command().getCommandLineString().contains("explicit remote value"));
        assertTrue(plan.startRequest().command().getEnvironment().isEmpty());
        assertEquals(GeneralCommandLine.ParentEnvironmentType.CONSOLE, plan.startRequest().command().getParentEnvironmentType());
    }

    public void testRemotePathsAndVenvUseTheSelectedRemoteRoot() {
        var options = new ShellRunOptions();
        options.setRunTarget("SSH");
        options.setEnvironmentKind("VENV");
        options.setEnvironmentPrefix(work().resolve("environment").toString());
        assertEquals("/remote/study/main.py", ScriptRunTarget.INSTANCE.targetPath("main.py", work(), "/remote/study"));
        assertEquals("/opt/remote.py", ScriptRunTarget.INSTANCE.targetPath("/opt/remote.py", work(), "/remote/study"));
        assertThrows(IllegalArgumentException.class, () -> ScriptRunTarget.INSTANCE.targetPath("../outside.py", work(), "/remote/study"));
        var command = ScriptRunEnvironment.INSTANCE.applyOnTarget(new GeneralCommandLine("python3").withParameters("main.py"),
                options, PathMacroManager.getInstance(getProject()), work(), "/remote/study");
        assertEquals("/bin/sh", command.getExePath());
        assertTrue(command.getParametersList().getList().contains("/remote/study/environment/bin/python"));
        assertTrue(command.getParametersList().getList().contains("/remote/study/environment"));
    }

    public void testRenvUsesTheSameSnapshotRootAsItsRemoteScript() {
        var run = (RScriptRunConfiguration) configuration(ConfigurationTypeUtil.findConfigurationType(RScriptRunType.class));
        run.getOptions().setEnvironmentKind("RENV");
        run.getOptions().setEnvironmentPrefix("environment");
        var args = run.entryArguments("/remote/study/main.R", false, work(), "/remote/study");
        assertEquals(List.of("--vanilla", "-e",
                "renv::load(project=\"/remote/study/environment\");source(\"/remote/study/main.R\",chdir=FALSE)"), args);
    }

    private ScriptRunConfiguration configuration(ConfigurationType type) {
        var run = (ScriptRunConfiguration) RunManager.getInstance(getProject())
                .createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
        run.getOptions().setRunTarget("SSH");
        run.getOptions().setRemoteProfileId(hostId.toString());
        run.getOptions().setWorkingDirectory(work().toString());
        run.getOptions().setScript("main.py");
        return run;
    }

    private List<ConfigurationType> types() {
        return List.of(ConfigurationTypeUtil.findConfigurationType(ShellRunType.class),
                ConfigurationTypeUtil.findConfigurationType(NextflowRunType.class),
                ConfigurationTypeUtil.findConfigurationType(SnakemakeRunType.class),
                ConfigurationTypeUtil.findConfigurationType(RScriptRunType.class),
                ConfigurationTypeUtil.findConfigurationType(JupyterRunType.class));
    }

    private void install(int port, String directory) {
        var state = new RemoteHosts.Snapshot();
        var entry = new RemoteHosts.Entry();
        entry.id = hostId.toString();
        entry.name = "Owned SSH profile";
        entry.host = "127.0.0.1";
        entry.port = port;
        entry.user = "fixture";
        entry.workingDirectory = directory;
        state.entries.add(entry);
        RemoteHosts.getInstance().loadState(state);
    }
}
