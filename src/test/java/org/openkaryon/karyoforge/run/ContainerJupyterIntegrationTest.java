package org.openkaryon.karyoforge.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.testFramework.PlatformTestUtil;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

public final class ContainerJupyterIntegrationTest extends ScriptRunTestCase {
    public void testActualJupyterServesAnAuthenticatedLoopbackPortAndStops() throws Exception {
        int port;
        try (var socket = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) { port = socket.getLocalPort(); }
        var type = ConfigurationTypeUtil.findConfigurationType(JupyterRunType.class);
        var run = (JupyterRunConfiguration) RunManager.getInstance(getProject())
                .createConfiguration(getName(), type.getConfigurationFactories()[0]).getConfiguration();
        var options = run.getOptions();
        options.setWorkingDirectory(work().toString());
        options.setRunTarget("DOCKER");
        options.setContainerRuntime(System.getProperty("karyoforge.container.docker.command"));
        options.setContainerImage(System.getProperty("karyoforge.container.jupyter.image"));
        options.setPort(port);
        options.setArguments("--allow-root --IdentityProvider.token=owned-container-fixture");
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        URI url = URI.create("http://127.0.0.1:" + port + "/api/kernelspecs?token=owned-container-fixture");
        try (var execution = launch(run)) {
            try {
                var authenticated = new java.util.concurrent.atomic.AtomicBoolean();
                PlatformTestUtil.waitWithEventsDispatching("The actual containerized Jupyter server accepts authenticated requests", () -> {
                    try {
                        if (client.send(HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(2)).GET().build(),
                                HttpResponse.BodyHandlers.ofString()).statusCode() == 200) authenticated.set(true);
                    } catch (Exception notReady) { /* Server startup is still in progress. */ }
                    return authenticated.get() || execution.process().isProcessTerminated();
                }, 45);
                assertTrue(execution.capture().getOutput().getStdout() + execution.capture().getOutput().getStderr(), authenticated.get());
                execution.process().destroyProcess();
                PlatformTestUtil.waitWithEventsDispatching("The native Jupyter container CLI terminates", execution.process()::isProcessTerminated, 25);
                var cleanup = execution.process().getUserData(OwnedContainerProcessHandler.CONTAINER_CLEANUP);
                assertNotNull(cleanup);
                PlatformTestUtil.waitForFuture(cleanup, 35_000);
                assertFalse(execution.capture().getOutput().getStderr(), cleanup.isCompletedExceptionally());
                assertThrows(java.io.IOException.class, () -> client.send(HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(2)).GET().build(),
                        HttpResponse.BodyHandlers.ofString()));
            } finally {
                if (!execution.process().isProcessTerminated()) execution.process().destroyProcess();
                PlatformTestUtil.waitWithEventsDispatching("The exact Jupyter fixture process is reaped", execution.process()::isProcessTerminated, 25);
                PlatformTestUtil.waitForFuture(execution.process().getUserData(OwnedContainerProcessHandler.CONTAINER_CLEANUP), 35_000);
            }
        }
    }
}
