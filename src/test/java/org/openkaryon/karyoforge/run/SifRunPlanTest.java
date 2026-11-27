package org.openkaryon.karyoforge.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationType;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.openapi.components.PathMacroManager;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.util.execution.ParametersListUtil;
import org.jdom.Element;
import java.nio.file.Files;
import java.util.List;

public final class SifRunPlanTest extends ScriptRunTestCase {
    public void testExplicitBridgeUsesLocalSifAndLiteralPayloadWithoutAnOciContainer() {
        var options = options("APPTAINER");
        var value = "comma,=equals;$(literal) \"quote\"\nnext line";
        var command = new GeneralCommandLine("python").withParameters("/workspace/probe.py", "", "two words")
                .withEnvironment("OWNED_VALUE", value).withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE);
        var plan = wrap(command, options);
        assertEquals(List.of("exec", "--no-eval", "--cleanenv", "--bind", "/mnt/d/project:/workspace", "--pwd",
                "/workspace", "--env", csv("OWNED_VALUE=" + value) + "," + csv("OWNED_VALUE=" + value),
                "/opt/owned image.sif", "python", "/workspace/probe.py", "", "two words"), plan.getCommand().getParametersList().getList());
        assertEquals("", plan.getContainerName());
        assertEquals("", plan.getOwner());
        assertTrue(plan.getEngine().isEmpty());
        assertEquals(command.getEnvironment(), plan.getCommand().getEnvironment());
        assertEquals(GeneralCommandLine.ParentEnvironmentType.NONE, plan.getCommand().getParentEnvironmentType());
    }

    public void testBothSifTargetsKeepRuntimePrefixAndInheritedImageEnvironment() {
        for (String target : List.of("APPTAINER", "SINGULARITY")) {
            var options = options(target);
            options.setInheritEnvironment(true);
            options.setContainerRuntime(ParametersListUtil.join(List.of(javaExecutable().toString(), "owned bridge", target)));
            var args = wrap(new GeneralCommandLine("/bin/sh").withParameters("-c", "exit 7"), options)
                    .getCommand().getParametersList().getList();
            assertEquals(List.of("owned bridge", target), args.subList(0, 2));
            assertFalse(args.contains("--cleanenv"));
            assertFalse(args.contains("--publish"));
            assertFalse(args.contains("--rm"));
            assertEquals(List.of("/bin/sh", "-c", "exit 7"), args.subList(args.size() - 3, args.size()));
        }
    }

    public void testLocalSifUnderTheBridgeAnchorIsMappedAndOutsideFilesRequireLinuxPaths() throws Exception {
        var options = options("APPTAINER");
        Files.writeString(work().resolve("owned image.sif"), "owned plan fixture");
        options.setContainerImage("owned image.sif");
        var args = wrap(new GeneralCommandLine("python"), options).getCommand().getParametersList().getList();
        assertTrue(args.toString(), args.contains("/mnt/d/project/owned image.sif"));
        options.setContainerImage("missing.sif");
        assertThrows(IllegalArgumentException.class, () -> wrap(new GeneralCommandLine("python"), options));
        var outside = Files.createTempFile("owned-sif-outside", ".sif");
        try {
            options.setContainerImage(outside.toString());
            if (SystemInfo.isWindows) {
                assertThrows(IllegalArgumentException.class, () -> wrap(new GeneralCommandLine("python"), options));
            } else {
                assertTrue(wrap(new GeneralCommandLine("python"), options).getCommand().getParametersList().getList()
                        .contains(outside.toString()));
            }
        } finally { Files.deleteIfExists(outside); }
    }

    public void testNativeLinuxCanUseItsOwnDirectoryAndWindowsRequiresAnExplicitMapping() throws Exception {
        var options = options("SINGULARITY");
        Files.writeString(work().resolve("owned.sif"), "owned plan fixture");
        options.setContainerImage("owned.sif");
        options.setLinuxWorkingDirectory("");
        if (SystemInfo.isWindows) {
            assertThrows(IllegalArgumentException.class, () -> wrap(new GeneralCommandLine("python"), options));
        } else {
            var args = wrap(new GeneralCommandLine("python"), options).getCommand().getParametersList().getList();
            assertEquals(work() + ":/workspace", args.get(args.indexOf("--bind") + 1));
            assertTrue(args.contains(work().resolve("owned.sif").toString()));
        }
    }

    public void testUnsupportedMappingsAndDownloadUrisFailBeforeAnyProcessStarts() {
        var options = options("APPTAINER");
        for (String mapping : List.of("relative", "/mnt/d/not,supported", "/mnt/d/not:supported", "/mnt/d/nul\u0000")) {
            options.setLinuxWorkingDirectory(mapping);
            assertThrows(IllegalArgumentException.class, () -> wrap(new GeneralCommandLine("python"), options));
        }
        options.setLinuxWorkingDirectory("/mnt/d/project");
        for (String image : List.of("docker://python:3.12", "https://host/image.sif", "instance://session", "--bad")) {
            options.setContainerImage(image);
            assertThrows(IllegalArgumentException.class, () -> wrap(new GeneralCommandLine("python"), options));
        }
    }

    public void testEveryScientificTypePersistsSifAndBridgeSettingsWithStableTargetNames() throws Exception {
        for (var type : List.<ConfigurationType>of(ConfigurationTypeUtil.findConfigurationType(ShellRunType.class),
                ConfigurationTypeUtil.findConfigurationType(NextflowRunType.class), ConfigurationTypeUtil.findConfigurationType(SnakemakeRunType.class),
                ConfigurationTypeUtil.findConfigurationType(RScriptRunType.class), ConfigurationTypeUtil.findConfigurationType(JupyterRunType.class))) {
            var factory = type.getConfigurationFactories()[0];
            var run = (ScriptRunConfiguration) RunManager.getInstance(getProject()).createConfiguration(getName(), factory).getConfiguration();
            run.getOptions().setRunTarget("SINGULARITY");
            run.getOptions().setContainerRuntime("wsl --distribution Science --exec singularity");
            run.getOptions().setContainerImage("/opt/tool image.sif");
            run.getOptions().setLinuxWorkingDirectory("/mnt/d/project");
            var xml = new Element("configuration");
            run.writeExternal(xml);
            var restored = (ScriptRunConfiguration) RunManager.getInstance(getProject()).createConfiguration("restored", factory).getConfiguration();
            restored.readExternal(xml);
            assertEquals(run.getOptions(), restored.getOptions());
            var clone = (ScriptRunConfiguration) run.clone();
            clone.getOptions().setLinuxWorkingDirectory("/another");
            assertEquals("/mnt/d/project", run.getOptions().getLinuxWorkingDirectory());
        }
    }

    public void testJupyterKeepsSifOnLoopbackWhileOciListensInsideItsNetwork() {
        var factory = ConfigurationTypeUtil.findConfigurationType(JupyterRunType.class).getConfigurationFactories()[0];
        var run = (JupyterRunConfiguration) RunManager.getInstance(getProject()).createConfiguration(getName(), factory).getConfiguration();
        for (String target : List.of("LOCAL", "APPTAINER", "SINGULARITY")) {
            run.getOptions().setRunTarget(target);
            assertTrue(run.entryArguments(null, false, work()).contains("--ServerApp.ip=127.0.0.1"));
        }
        for (String target : List.of("DOCKER", "PODMAN")) {
            run.getOptions().setRunTarget(target);
            assertTrue(run.entryArguments(null, false, work()).contains("--ServerApp.ip=0.0.0.0"));
        }
    }

    private static String csv(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private ShellRunOptions options(String target) {
        var options = new ShellRunOptions();
        options.setRunTarget(target);
        options.setContainerRuntime(ParametersListUtil.join(List.of(javaExecutable().toString())));
        options.setContainerImage("/opt/owned image.sif");
        options.setLinuxWorkingDirectory("/mnt/d/project");
        options.setInheritEnvironment(false);
        return options;
    }

    private ScriptRunPlan wrap(GeneralCommandLine command, ScriptRunOptions options) {
        return ScriptRunTarget.INSTANCE.wrap(command, options, PathMacroManager.getInstance(getProject()), work());
    }
}
