package org.openkaryon.karyoforge.run;

import com.google.gson.Gson;
import com.intellij.openapi.progress.EmptyProgressIndicator;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.util.Computable;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.intellij.util.execution.ParametersListUtil;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public final class EnvironmentDiscoveryTest extends ScriptRunTestCase {
    public void testProjectMarkersAndPrunedDirectories() throws Exception {
        var root = work();
        Files.writeString(root.resolve("renv.lock"), "{}");
        var venv = Files.createDirectories(root.resolve("owned venv"));
        Files.writeString(venv.resolve("pyvenv.cfg"), "home = owned");
        var conda = Files.createDirectories(root.resolve("owned conda/conda-meta")).getParent();
        Files.writeString(Files.createDirectories(venv.resolve("nested")).resolve("pyvenv.cfg"), "");
        for (var name : List.of(".git", ".gradle", ".intellijPlatform", "node_modules", "build", "__pycache__", "renv")) {
            Files.writeString(Files.createDirectories(root.resolve(name).resolve("hidden")).resolve("pyvenv.cfg"), "");
        }
        Files.writeString(Files.createDirectories(root.resolve("one/two/three/deep")).resolve("pyvenv.cfg"), "");
        var result = discover(RunEnvironmentKind.LOCAL, "", Map.of(), true);
        assertEmpty(result.getProblems());
        assertEquals(3, result.getCandidates().size());
        assertTrue(result.getCandidates().stream().anyMatch(c -> c.getKind() == RunEnvironmentKind.RENV && c.getPath().equals(root)));
        assertTrue(result.getCandidates().stream().anyMatch(c -> c.getKind() == RunEnvironmentKind.VENV && c.getPath().equals(venv)));
        assertTrue(result.getCandidates().stream().anyMatch(c -> c.getKind() == RunEnvironmentKind.CONDA && c.getPath().equals(conda)));
    }

    public void testSelectedManagerArgumentsVariablesAndDeduplication() throws Exception {
        var prefix = Files.createDirectories(work().resolve("listed env/conda-meta")).getParent();
        var uninstalled = Files.createDirectories(work().resolve("empty root"));
        var missing = work().resolve("missing");
        String response = new Gson().toJson(Map.of("envs", List.of(prefix.toString(), prefix.toString(), uninstalled.toString(), missing.toString())));
        String command = manager("""
                if (!java.util.List.of(args).equals(java.util.List.of("env", "list", "--json"))) throw new AssertionError("Changed query");
                if (!"owned-path".equals(System.getenv("PATH"))) throw new AssertionError("Changed explicit environment");
                if (!"selected-manager".equals(System.getenv("DISCOVERY_PROBE"))) throw new AssertionError("Missing explicit variable");
                System.out.println(RESPONSE);
                """.replace("RESPONSE", new Gson().toJson(response)));
        var result = discover(RunEnvironmentKind.MICROMAMBA, command, Map.of("PATH", "owned-path", "DISCOVERY_PROBE", "selected-manager"), false);
        assertEquals(1, result.getCandidates().size());
        assertEquals(RunEnvironmentKind.MICROMAMBA, result.getCandidates().getFirst().getKind());
        assertEquals(prefix, result.getCandidates().getFirst().getPath());
        assertEquals(command, result.getCandidates().getFirst().getManager());
        assertEquals(1, result.getProblems().size());
        assertTrue(result.getProblems().getFirst().contains("Listed environment does not exist"));
    }

    public void testOnlyTheSelectedManagerIsQueried() throws Exception {
        var launched = work().resolve("unexpected-launch.txt");
        String command = manager("java.nio.file.Files.writeString(java.nio.file.Path.of(" + new Gson().toJson(launched.toString()) + "), \"launched\");");
        var inventory = discover(RunEnvironmentKind.LOCAL, command, Map.of(), true);
        assertEmpty(inventory.getCandidates());
        assertEmpty(inventory.getProblems());
        assertFalse(Files.exists(launched));
    }

    public void testQueryFailuresRetainProjectCandidates() throws Exception {
        Files.writeString(Files.createDirectories(work().resolve("owned venv")).resolve("pyvenv.cfg"), "");
        for (String source : List.of(
                "System.err.println(\"owned manager error\"); System.exit(7);",
                "System.out.println(\"not JSON\");",
                "System.out.println(\"{}\");")) {
            var result = discover(RunEnvironmentKind.CONDA, manager(source), Map.of(), true);
            assertEquals(1, result.getCandidates().size());
            assertEquals(RunEnvironmentKind.VENV, result.getCandidates().getFirst().getKind());
            assertFalse(result.getProblems().isEmpty());
        }
    }

    public void testUnreachableManagerAndMissingDirectoryAreReported() throws Exception {
        var result = discover(RunEnvironmentKind.MAMBA, ParametersListUtil.join(List.of(work().resolve("absent-manager").toString())), Map.of(), false);
        assertEquals(1, result.getProblems().size());
        assertTrue(result.getProblems().getFirst().contains("Environment manager query"));
        var missing = RunEnvironmentDiscovery.INSTANCE.discover(work().resolve("absent"), RunEnvironmentKind.LOCAL, "", Map.of(), true);
        assertEmpty(missing.getCandidates());
        assertEquals(List.of("Working directory does not exist."), missing.getProblems());
    }

    public void testDirectoryBudgetIsReported() throws Exception {
        for (int i = 0; i < 1025; i++) Files.createDirectory(work().resolve("directory-" + i));
        var inventory = discover(RunEnvironmentKind.LOCAL, "", Map.of(), true);
        assertTrue(inventory.getProblems().toString(), inventory.getProblems().stream().anyMatch(s -> s.contains("1024 directories")));
    }

    public void testCancellationTerminatesTheOwnedManagerQuery() throws Exception {
        var marker = work().resolve("manager.pid");
        String command = manager("java.nio.file.Files.writeString(java.nio.file.Path.of(" + new Gson().toJson(marker.toString())
                + "), Long.toString(ProcessHandle.current().pid())); Thread.sleep(60000);");
        var indicator = new EmptyProgressIndicator();
        var future = AppExecutorUtil.getAppExecutorService().submit(() ->
                ProgressManager.getInstance().runProcess((Computable<EnvironmentInventory>) () ->
                        RunEnvironmentDiscovery.INSTANCE.discover(work(), RunEnvironmentKind.CONDA, command, Map.of(), true), indicator));
        try {
            PlatformTestUtil.waitWithEventsDispatching("The owned manager query starts", () -> Files.exists(marker), 20);
            long pid = Long.parseLong(Files.readString(marker));
            indicator.cancel();
            var error = org.junit.Assert.assertThrows(java.util.concurrent.ExecutionException.class, () -> future.get(15, TimeUnit.SECONDS));
            assertInstanceOf(error.getCause(), ProcessCanceledException.class);
            PlatformTestUtil.waitWithEventsDispatching("Cancellation terminates the query process",
                    () -> ProcessHandle.of(pid).map(p -> !p.isAlive()).orElse(true), 10);
        } finally {
            indicator.cancel();
        }
    }

    public void testManagerTimeoutTerminatesTheOwnedQuery() throws Exception {
        var marker = work().resolve("timeout-manager.pid");
        String command = manager("java.nio.file.Files.writeString(java.nio.file.Path.of(" + new Gson().toJson(marker.toString())
                + "), Long.toString(ProcessHandle.current().pid())); Thread.sleep(60000);");
        var result = discover(RunEnvironmentKind.CONDA, command, Map.of(), true);
        assertTrue(result.getProblems().toString(), result.getProblems().stream().anyMatch(s -> s.contains("10 seconds")));
        long pid = Long.parseLong(Files.readString(marker));
        PlatformTestUtil.waitWithEventsDispatching("Timeout terminates the owned manager query",
                () -> ProcessHandle.of(pid).map(p -> !p.isAlive()).orElse(true), 10);
    }

    public void testDiscoveryLeavesTheSavedAndVisibleSelectionUnchanged() throws Exception {
        Files.writeString(Files.createDirectories(work().resolve("owned venv")).resolve("pyvenv.cfg"), "");
        var type = com.intellij.execution.configurations.ConfigurationTypeUtil.findConfigurationType(ShellRunType.class);
        var run = (ShellRunConfiguration) com.intellij.execution.RunManager.getInstance(getProject())
                .createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
        run.getOptions().setWorkingDirectory(work().toString());
        var editor = run.getConfigurationEditor();
        com.intellij.openapi.util.Disposer.register(getTestRootDisposable(), editor);
        editor.resetFrom(run);
        var component = editor.getComponent();
        find(component, "findRunEnvironments", javax.swing.JButton.class).doClick();
        var status = find(component, "runEnvironmentDiscoveryStatus", javax.swing.JLabel.class);
        PlatformTestUtil.waitWithEventsDispatching("Explicit discovery returns project candidates",
                () -> status.getText().equals("Choose a result to select it."), 20);
        assertEquals("LOCAL", run.getOptions().getEnvironmentKind());
        assertEquals(RunEnvironmentKind.LOCAL, find(component, "runEnvironmentKind", javax.swing.JComboBox.class).getSelectedItem());
        assertEquals("", find(component, "runEnvironmentPrefix", javax.swing.JTextField.class).getText());
    }

    public void testOnlyRConfigurationsOfferDiscoveredRenvProjects() throws Exception {
        Files.writeString(work().resolve("renv.lock"), "{}");
        var shell = com.intellij.execution.configurations.ConfigurationTypeUtil.findConfigurationType(ShellRunType.class);
        var r = com.intellij.execution.configurations.ConfigurationTypeUtil.findConfigurationType(RScriptRunType.class);
        for (var type : List.of(shell, r)) {
            var run = (ScriptRunConfiguration) com.intellij.execution.RunManager.getInstance(getProject())
                    .createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
            run.getOptions().setWorkingDirectory(work().toString());
            var editor = run.getConfigurationEditor();
            com.intellij.openapi.util.Disposer.register(getTestRootDisposable(), editor);
            editor.resetFrom(run);
            var component = editor.getComponent();
            find(component, "findRunEnvironments", javax.swing.JButton.class).doClick();
            var status = find(component, "runEnvironmentDiscoveryStatus", javax.swing.JLabel.class);
            String expected = type == r ? "Choose a result to select it." : "No existing environments found; enter a path manually.";
            PlatformTestUtil.waitWithEventsDispatching("The editor offers only supported environment kinds",
                    () -> status.getText().equals(expected), 20);
            assertEquals("LOCAL", run.getOptions().getEnvironmentKind());
        }
    }

    public void testDiscoveryDoesNotTraverseDirectoryLinks() throws Exception {
        var target = Files.createTempDirectory("owned-discovery-link-");
        var link = work().resolve("linked environment");
        try {
            Files.writeString(target.resolve("pyvenv.cfg"), "");
            if (com.intellij.openapi.util.SystemInfo.isWindows) {
                var process = new ProcessBuilder("cmd.exe", "/c", "mklink", "/J", link.toString(), target.toString())
                        .redirectErrorStream(true).start();
                assertTrue(process.waitFor(10, TimeUnit.SECONDS));
                assertEquals(new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8), 0, process.exitValue());
            } else {
                Files.createSymbolicLink(link, target);
            }
            var result = discover(RunEnvironmentKind.LOCAL, "", Map.of(), true);
            assertEmpty(result.getProblems());
            assertEmpty(result.getCandidates());
            assertTrue(Files.isRegularFile(target.resolve("pyvenv.cfg")));
        } finally {
            Files.deleteIfExists(link);
            Files.deleteIfExists(target.resolve("pyvenv.cfg"));
            Files.deleteIfExists(target);
        }
    }

    public void testClosingTheEditorCancelsItsOwnedManagerQuery() throws Exception {
        var marker = work().resolve("editor-manager.pid");
        String command = manager("java.nio.file.Files.writeString(java.nio.file.Path.of(" + new Gson().toJson(marker.toString())
                + "), Long.toString(ProcessHandle.current().pid())); Thread.sleep(60000);");
        var type = com.intellij.execution.configurations.ConfigurationTypeUtil.findConfigurationType(ShellRunType.class);
        var run = (ShellRunConfiguration) com.intellij.execution.RunManager.getInstance(getProject())
                .createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
        run.getOptions().setWorkingDirectory(work().toString());
        run.getOptions().setEnvironmentKind("CONDA");
        run.getOptions().setEnvironmentManager(command);
        var editor = run.getConfigurationEditor();
        com.intellij.openapi.util.Disposer.register(getTestRootDisposable(), editor);
        editor.resetFrom(run);
        find(editor.getComponent(), "findRunEnvironments", javax.swing.JButton.class).doClick();
        PlatformTestUtil.waitWithEventsDispatching("The editor starts its owned environment query", () -> Files.exists(marker), 20);
        long pid = Long.parseLong(Files.readString(marker));
        com.intellij.openapi.util.Disposer.dispose(editor);
        PlatformTestUtil.waitWithEventsDispatching("Closing the editor stops the query",
                () -> ProcessHandle.of(pid).map(p -> !p.isAlive()).orElse(true), 15);
    }

    private static <T extends java.awt.Component> T find(java.awt.Component component, String name, Class<T> type) {
        if (type.isInstance(component) && name.equals(component.getName())) return type.cast(component);
        if (component instanceof java.awt.Container container) {
            for (var child : container.getComponents()) {
                var found = find(child, name, type);
                if (found != null) return found;
            }
        }
        return null;
    }

    private String manager(String body) throws Exception {
        var file = work().resolve("OwnedManager.java");
        Files.writeString(file, "class OwnedManager { public static void main(String[] args) throws Exception { " + body + " } }");
        return ParametersListUtil.join(List.of(javaExecutable().toString(), file.toString()));
    }

    private EnvironmentInventory discover(RunEnvironmentKind kind, String command, Map<String, String> variables, boolean inherit) throws Exception {
        return AppExecutorUtil.getAppExecutorService().submit(() ->
                RunEnvironmentDiscovery.INSTANCE.discover(work(), kind, command, variables, inherit)).get(20, TimeUnit.SECONDS);
    }
}
