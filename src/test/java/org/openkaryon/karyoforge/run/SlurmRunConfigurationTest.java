package org.openkaryon.karyoforge.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationType;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.openapi.components.PathMacroManager;
import org.jdom.Element;
import org.openkaryon.karyoforge.remote.RemoteHosts;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.UUID;

public final class SlurmRunConfigurationTest extends ScriptRunTestCase {
    private RemoteHosts.Snapshot original;
    private final UUID id = UUID.randomUUID();

    @Override protected void setUp() throws Exception {
        super.setUp();
        original = RemoteHosts.getInstance().getState();
        install(22);
    }

    @Override protected void tearDown() throws Exception {
        try { RemoteHosts.getInstance().loadState(original); }
        finally { super.tearDown(); }
    }

    public void testAllFiveNativeTypesPersistSchedulerOptionsWithoutConnecting() throws Exception {
        try (var listener = new ServerSocket(0)) {
            listener.setSoTimeout(150);
            install(listener.getLocalPort());
            for (var type : types()) {
                var run = configuration(type);
                var options = run.getOptions();
                options.setSlurmName("Owned scientific job");
                options.setSlurmPartition("compute");
                options.setSlurmTime("00:03:00");
                options.setSlurmCpus(2);
                options.setSlurmMemory("64M");
                options.setSlurmLogs("logs % literal");
                run.checkConfiguration();
                var xml = new Element("configuration");
                run.writeExternal(xml);
                var restored = configuration(type);
                restored.readExternal(xml);
                assertEquals(options, restored.getOptions());
                var clone = (ScriptRunConfiguration) run.clone();
                clone.getOptions().setSlurmCpus(1);
                assertEquals(2, options.getSlurmCpus());
            }
            assertThrows(SocketTimeoutException.class, listener::accept);
        }
    }

    public void testInvalidResourcesAndMissingProfilesFailBeforeExecution() {
        var run = configuration(types().getFirst());
        run.getOptions().setSlurmCpus(0);
        assertThrows(com.intellij.execution.configurations.RuntimeConfigurationError.class, run::checkConfiguration);
        run.getOptions().setSlurmCpus(1);
        run.getOptions().setSlurmTime("invalid");
        assertThrows(com.intellij.execution.configurations.RuntimeConfigurationError.class, run::checkConfiguration);
        run.getOptions().setSlurmTime("00:01:00");
        run.getOptions().setRemoteProfileId(UUID.randomUUID().toString());
        assertThrows(com.intellij.execution.configurations.RuntimeConfigurationError.class, run::checkConfiguration);
    }

    public void testPreparedSubmissionKeepsTheOriginalHostDirectoryAndLiteralInput() {
        var options = configuration(types().getFirst()).getOptions();
        options.setRemoteWorkingDirectory("/remote/selected");
        options.setSlurmLogs("logs % literal");
        var context = SshRunTarget.INSTANCE.context(options, PathMacroManager.getInstance(getProject()));
        install(2222);
        var plan = SlurmRunTarget.INSTANCE.wrap(new GeneralCommandLine("python3")
                .withParameters("/remote/selected/main.py", "", "literal;$()").withEnvironment("VALUE", "private literal input"),
                options, work(), context).getSlurm();
        assertNotNull(plan);
        assertEquals(22, plan.receipt().profile().port());
        assertEquals("/remote/selected", plan.receipt().directory());
        assertTrue(plan.receipt().stdout().startsWith("/remote/selected/logs % literal/"));
        assertFalse(plan.submitRequest().command().getCommandLineString().contains("private literal input"));
        assertTrue(plan.submitRequest().command().getEnvironment().isEmpty());
    }

    private ScriptRunConfiguration configuration(ConfigurationType type) {
        var run = (ScriptRunConfiguration) RunManager.getInstance(getProject()).createConfiguration(getName(),
                type.getConfigurationFactories()[0]).getConfiguration();
        run.getOptions().setRunTarget("SLURM");
        run.getOptions().setRemoteProfileId(id.toString());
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

    private void install(int port) {
        var state = new RemoteHosts.Snapshot();
        var entry = new RemoteHosts.Entry();
        entry.id = id.toString(); entry.name = "Owned scheduler profile"; entry.host = "127.0.0.1";
        entry.port = port; entry.user = "fixture"; entry.workingDirectory = "/remote";
        state.entries.add(entry);
        RemoteHosts.getInstance().loadState(state);
    }
}
