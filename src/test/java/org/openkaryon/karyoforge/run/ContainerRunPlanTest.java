package org.openkaryon.karyoforge.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationType;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.openapi.components.PathMacroManager;
import com.intellij.util.execution.ParametersListUtil;
import org.jdom.Element;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public final class ContainerRunPlanTest extends ScriptRunTestCase {
    public void testDockerUsesLiteralArgumentsExplicitVariablesAndOwnedIdentity() {
        var options = options();
        var command = new GeneralCommandLine("python").withParameters("-c", "literal;$()", "", "two words")
                .withEnvironment("OWNED_VALUE", "literal value;$()")
                .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE);
        var plan = wrap(command, options);
        var args = plan.getCommand().getParametersList().getList();
        assertTrue(args.toString(), args.containsAll(List.of("run", "--rm", "--pull=never", "--init", "--name", "--label",
                "--mount", "type=bind,source=" + work() + ",target=/workspace", "--workdir", "/workspace")));
        assertEquals("OWNED_VALUE", args.get(args.indexOf("--env") + 1));
        assertFalse(args.contains("literal value;$()"));
        assertEquals("literal value;$()", plan.getCommand().getEnvironment().get("OWNED_VALUE"));
        assertEquals(GeneralCommandLine.ParentEnvironmentType.NONE, plan.getCommand().getParentEnvironmentType());
        assertEquals(List.of("--entrypoint", "python", "owned-image:local", "-c", "literal;$()", "", "two words"),
                args.subList(args.indexOf("--entrypoint"), args.size()));
        assertEquals("karyoforge-" + plan.getOwner(), plan.getContainerName());
        assertTrue(args.contains(ScriptRunTarget.OWNER_LABEL + "=" + plan.getOwner()));
        assertFalse(plan.getContainerName().equals(wrap(command, options).getContainerName()));
    }

    public void testPathsAreMappedOrRejectedWithoutConsultingImageFiles() {
        assertEquals("/workspace/script with spaces.py", ScriptRunTarget.INSTANCE.targetPath("script with spaces.py", work()));
        assertEquals("/workspace/input.py", ScriptRunTarget.INSTANCE.targetPath(work().resolve("input.py").toString(), work()));
        assertEquals("/opt/image-only.py", ScriptRunTarget.INSTANCE.targetPath("/opt/image-only.py", work()));
        assertEquals("/opt/env:variant/input.py", ScriptRunTarget.INSTANCE.targetPath("/opt/env:variant/input.py", work()));
        assertThrows(IllegalArgumentException.class, () -> ScriptRunTarget.INSTANCE.targetPath("../outside.py", work()));
        if (com.intellij.openapi.util.SystemInfo.isWindows) {
            assertThrows(IllegalArgumentException.class, () -> ScriptRunTarget.INSTANCE.targetPath("Z:/outside.py", work()));
        }
    }

    public void testContainerEnvironmentsUseLiteralTargetPrefixes() {
        var options = options();
        options.setEnvironmentKind("VENV");
        options.setEnvironmentPrefix("/opt/owned env's; literal");
        var venv = ScriptRunEnvironment.INSTANCE.applyInContainer(new GeneralCommandLine("python3.12").withParameters("script.py", ""),
                options, PathMacroManager.getInstance(getProject()), work());
        assertEquals("/bin/sh", venv.getExePath());
        assertEquals("/opt/owned env's; literal", venv.getParametersList().getList().get(3));
        assertTrue(venv.getParametersList().getList().contains("/opt/owned env's; literal/bin/python"));
        assertEquals("", venv.getParametersList().getList().getLast());
        options.setEnvironmentKind("MICROMAMBA");
        options.setEnvironmentPrefix("owned prefix");
        options.setEnvironmentManager("micromamba --no-rc");
        var managed = ScriptRunEnvironment.INSTANCE.applyInContainer(new GeneralCommandLine("python").withParameters("script.py"),
                options, PathMacroManager.getInstance(getProject()), work());
        assertEquals("micromamba", managed.getExePath());
        assertEquals(List.of("--no-rc", "run", "--prefix", "/workspace/owned prefix", "python", "script.py"),
                managed.getParametersList().getList());
    }

    public void testInvalidRuntimeImageAndMountFailBeforeExecution() throws Exception {
        var options = options();
        options.setContainerRuntime("");
        assertThrows(IllegalArgumentException.class, () -> wrap(new GeneralCommandLine("python"), options));
        options.setContainerRuntime(ParametersListUtil.join(List.of(javaExecutable().toString())));
        options.setContainerImage("--invalid");
        assertThrows(IllegalArgumentException.class, () -> wrap(new GeneralCommandLine("python"), options));
        options.setContainerImage("owned-image:local");
        var comma = Files.createDirectories(work().resolve("not,supported"));
        assertThrows(IllegalArgumentException.class, () -> ScriptRunTarget.INSTANCE.wrap(new GeneralCommandLine("python"),
                options, PathMacroManager.getInstance(getProject()), comma));
        options.setRunTarget("UNKNOWN");
        assertThrows(IllegalArgumentException.class, () -> wrap(new GeneralCommandLine("python"), options));
    }

    public void testNativeTypesSaveTargetRuntimeAndImage() throws Exception {
        for (var type : List.<ConfigurationType>of(ConfigurationTypeUtil.findConfigurationType(ShellRunType.class),
                ConfigurationTypeUtil.findConfigurationType(NextflowRunType.class), ConfigurationTypeUtil.findConfigurationType(SnakemakeRunType.class),
                ConfigurationTypeUtil.findConfigurationType(RScriptRunType.class), ConfigurationTypeUtil.findConfigurationType(JupyterRunType.class))) {
            var run = (ScriptRunConfiguration) RunManager.getInstance(getProject())
                    .createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
            assertEquals("LOCAL", run.getOptions().getRunTarget());
            run.getOptions().setRunTarget("PODMAN");
            run.getOptions().setContainerRuntime("podman --connection owned");
            run.getOptions().setContainerImage("owned-image:local");
            var xml = new Element("configuration");
            run.writeExternal(xml);
            var restored = (ScriptRunConfiguration) RunManager.getInstance(getProject())
                    .createConfiguration("restored", type.getConfigurationFactories()[0]).getConfiguration();
            restored.readExternal(xml);
            assertEquals(run.getOptions(), restored.getOptions());
        }
    }

    public void testJupyterPublishesOnlyTheChosenLoopbackPort() {
        var options = new JupyterRunOptions();
        options.setRunTarget("DOCKER");
        options.setContainerRuntime(ParametersListUtil.join(List.of(javaExecutable().toString())));
        options.setContainerImage("owned-image:local");
        options.setPort(9991);
        var args = wrap(new GeneralCommandLine("jupyter"), options).getCommand().getParametersList().getList();
        assertEquals("127.0.0.1:9991:9991", args.get(args.indexOf("--publish") + 1));
    }

    public void testOnlyExactFailedAbsenceResponsesCountAsAbsent() {
        String name = "karyoforge-controlled";
        for (String text : List.of("Error: No such object: " + name,
                "Error response from daemon: No such container: " + name,
                "Error: no container with name or ID \"" + name + "\" found: no such container")) {
            assertTrue(text, OwnedContainerEngine.INSTANCE.absent(new EngineResult(1, false, 1, "", text), name));
        }
        for (String text : List.of("No such container: " + name + "-another", "Cannot connect to daemon for " + name)) {
            assertFalse(OwnedContainerEngine.INSTANCE.absent(new EngineResult(1, false, 1, "", text), name));
        }
        assertFalse(OwnedContainerEngine.INSTANCE.absent(new EngineResult(0, false, 1, "", "No such object: " + name), name));
        assertFalse(OwnedContainerEngine.INSTANCE.absent(new EngineResult(1, true, 1, "", "No such object: " + name), name));
    }

    public void testCleanupDiagnosticsRedactCommonCredentials() {
        String text = OwnedContainerEngine.INSTANCE.safe("token=fixture-sensitive https://login:credential@host/x?api_key=hidden Authorization: Bearer private");
        assertFalse(text, text.contains("fixture-sensitive"));
        assertFalse(text, text.contains("credential"));
        assertFalse(text, text.contains("hidden"));
        assertFalse(text, text.contains("Bearer private"));
        assertTrue(text, text.contains("[redacted]"));
    }

    private ShellRunOptions options() {
        var options = new ShellRunOptions();
        options.setRunTarget("DOCKER");
        options.setContainerRuntime(ParametersListUtil.join(List.of(javaExecutable().toString())));
        options.setContainerImage("owned-image:local");
        return options;
    }

    private ScriptRunPlan wrap(GeneralCommandLine command, ScriptRunOptions options) {
        return ScriptRunTarget.INSTANCE.wrap(command, options, PathMacroManager.getInstance(getProject()), work());
    }
}
