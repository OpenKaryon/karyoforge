package org.openkaryon.karyoforge.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.testFramework.PlatformTestUtil;

import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

public final class JupyterRuntimeIntegrationTest extends ScriptRunTestCase {
    public void testServerServesTheSelectedDirectoryAndStopsThroughRunManager() throws Exception {
        var directory = work();
        Files.writeString(directory.resolve("owned-result.txt"), "owned Jupyter content");
        int port;
        try (var socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        var run = newRun(port);
        var uri = URI.create("http://127.0.0.1:" + port + "/api/contents/owned-result.txt?token=owned-runtime-token");
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
                var execution = launch(run)) {
            PlatformTestUtil.waitWithEventsDispatching("Jupyter serves the selected project",
                    () -> contents(client, uri).contains("owned Jupyter content"), 80);
            assertFalse(execution.process().isProcessTerminated());
            var denied = uri.resolve("/api/contents/owned-result.txt");
            var response = client.send(HttpRequest.newBuilder(denied).timeout(Duration.ofSeconds(2)).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(403, response.statusCode());
            execution.process().destroyProcess();
            PlatformTestUtil.waitWithEventsDispatching("Stop terminates the owned Jupyter server",
                    execution.process()::isProcessTerminated, 25);
            PlatformTestUtil.waitWithEventsDispatching("The owned Jupyter port closes",
                    () -> contents(client, uri).isEmpty(), 15);
        }
    }

    public void testOccupiedPortDoesNotSelectAnotherPort() throws Exception {
        try (var occupied = new ServerSocket(0); var execution = launch(newRun(occupied.getLocalPort()))) {
            PlatformTestUtil.waitWithEventsDispatching("Jupyter reports the occupied port",
                    execution.process()::isProcessTerminated, 80);
            assertTrue(execution.capture().getOutput().getStderr(), execution.process().getExitCode() != 0);
        }
    }

    private JupyterRunConfiguration newRun(int port) {
        var type = ConfigurationTypeUtil.findConfigurationType(JupyterRunType.class);
        var run = (JupyterRunConfiguration) RunManager.getInstance(getProject())
                .createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
        var options = run.getOptions();
        options.setCommand(System.getProperty("karyoforge.jupyter.command"));
        options.setWorkingDirectory(work().toString());
        options.setPort(port);
        options.setArguments("--IdentityProvider.token=owned-runtime-token");
        options.setEnvironment(new LinkedHashMap<>(Map.of(
                "JUPYTER_CONFIG_DIR", work().resolve("jupyter-config").toString(),
                "JUPYTER_DATA_DIR", work().resolve("jupyter-data").toString(),
                "JUPYTER_RUNTIME_DIR", work().resolve("jupyter-runtime").toString(),
                "IPYTHONDIR", work().resolve("ipython").toString())));
        return run;
    }

    private static String contents(HttpClient client, URI uri) {
        try {
            var response = client.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(1)).build(),
                    HttpResponse.BodyHandlers.ofString());
            return response.statusCode() == 200 ? response.body() : "";
        } catch (Exception unavailable) {
            return "";
        }
    }
}
