package org.openkaryon.karyoforge.notebook.runtime;

import com.google.gson.JsonObject;
import junit.framework.TestCase;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public final class NotebookRemoteServerTest extends TestCase {
    private String base;
    private String secret;

    @Override protected void setUp() {
        base = System.getenv("KARYOFORGE_JUPYTER_TEST_URL");
        secret = System.getenv("KARYOFORGE_JUPYTER_TEST_TOKEN");
        assertNotNull("Run against an explicitly supplied isolated Jupyter Server", base);
        assertNotNull("Provide the fixture token in the test process environment", secret);
    }

    private JupyterConnection connection(String id, String directory) {
        String ca = System.getenv("KARYOFORGE_JUPYTER_TEST_CA");
        return new JupyterConnection(base, secret, ca == null || ca.isBlank() ? null : Path.of(ca), "python3", id, directory);
    }

    public void testOwnedKernelSharesStateOperatesInSelectedDirectoryAndIsDeleted() throws Exception {
        var connection = connection("", "owned-work");
        try (var client = new JupyterServerClient(connection)) {
            assertTrue(client.kernelSpecs().get(15, TimeUnit.SECONDS).stream().anyMatch(spec -> spec.name().equals("python3")));
            int before = size(client);
            var kernel = new RemoteNotebookKernel(connection);
            try {
                kernel.start();
                assertEquals(before + 1, size(client));
                var result = kernel.execute("from pathlib import Path\nvalue = 41\nprint(Path.cwd().name)");
                assertEquals("ok", result.status());
                assertTrue(result.outputs().toString(), result.outputs().toString().contains("owned-work"));
                var promptResult = kernel.execute("print('received ' + input('value?')); print(value + 1)",
                        () -> {}, ignored -> {}, prompt -> {
                            try { assertTrue(prompt.reply("from-client".toCharArray())); }
                            catch (java.io.IOException failure) { throw new AssertionError(failure); }
                        });
                assertTrue(promptResult.outputs().toString(), promptResult.outputs().toString().contains("received from-client"));
                assertTrue(promptResult.outputs().toString(), promptResult.outputs().toString().contains("42"));
            } finally { kernel.close(); awaitClosed(kernel); }
            assertEquals(before, size(client));
        }
    }

    public void testLongUnicodeServerPathUsesTheRequestedDirectory() throws Exception {
        String root = "owned-work/fixture-" + java.util.UUID.randomUUID();
        String path = root + "/данные проекта".repeat(22) + "/результаты";
        assertTrue(path.length() > 260);
        var setup = new RemoteNotebookKernel(connection("", ""));
        try {
            setup.start();
            assertEquals("ok", setup.execute("from pathlib import Path\nfolder = Path('" + path + "')\n"
                    + "folder.mkdir(parents=True)\n(folder / 'marker').write_text('fixture-ready')").status());
            try {
                var kernel = new RemoteNotebookKernel(connection("", path.replace('/', '\\')));
                try {
                    kernel.start();
                    var result = kernel.execute("from pathlib import Path\nprint(Path('marker').read_text())");
                    assertEquals(result.outputs().toString(), "ok", result.status());
                    assertTrue(result.outputs().toString().contains("fixture-ready"));
                } finally { kernel.close(); awaitClosed(kernel); }
            } finally {
                assertEquals("ok", setup.execute("(folder / 'marker').unlink()\n"
                        + "while folder != Path('owned-work'):\n    folder.rmdir()\n    folder = folder.parent").status());
            }
        } finally { setup.close(); awaitClosed(setup); }
    }

    public void testExistingKernelSurvivesDetachAndReconnect() throws Exception {
        try (var client = new JupyterServerClient(connection("", ""))) {
            var configuration = new JsonObject();
            configuration.addProperty("name", "python3");
            String id = client.json("POST", "api/kernels", configuration).get(15, TimeUnit.SECONDS).get("id").getAsString();
            try {
                var first = new RemoteNotebookKernel(connection(id, "irrelevant"));
                try {
                    first.start();
                    assertEquals("ok", first.execute("saved = 73").status());
                    var awaitingInput = new CompletableFuture<Void>();
                    var executionEnded = new CompletableFuture<Void>();
                    Thread.ofVirtual().start(() -> {
                        try {
                            first.execute("input('waiting'); saved = -1", () -> {}, ignored -> {},
                                    prompt -> awaitingInput.complete(null));
                            executionEnded.completeExceptionally(new AssertionError("A detached execution must end in the client"));
                        } catch (java.io.IOException expected) {
                            executionEnded.complete(null);
                        } catch (Exception failure) {
                            executionEnded.completeExceptionally(failure);
                        }
                    });
                    awaitingInput.get(20, TimeUnit.SECONDS);
                    first.close();
                    executionEnded.get(10, TimeUnit.SECONDS);
                } finally { first.close(); awaitClosed(first); }
                assertEquals(id, client.json("GET", "api/kernels/" + id, null).get(15, TimeUnit.SECONDS).get("id").getAsString());
                var reopened = new RemoteNotebookKernel(connection(id, ""));
                try {
                    reopened.start();
                    assertTrue(reopened.execute("print(saved)").outputs().toString().contains("73"));
                } finally { reopened.close(); awaitClosed(reopened); }
            } finally { client.json("DELETE", "api/kernels/" + id, null).get(15, TimeUnit.SECONDS); }
        }
    }

    public void testWrongTokenIsRejectedAndHttpsRequiresTrust() throws Exception {
        var correct = connection("", "");
        var rejected = new JupyterConnection(base, secret + "-invalid", correct.certificate(), "python3", "", "");
        try (var client = new JupyterServerClient(rejected)) {
            try { client.kernelSpecs().get(15, TimeUnit.SECONDS); fail("The server must reject incorrect credentials"); }
            catch (java.util.concurrent.ExecutionException expected) {
                assertTrue(expected.getCause().getMessage().contains("HTTP 403") || expected.getCause().getMessage().contains("HTTP 401"));
            }
        }
        if (correct.certificate() != null) {
            var withoutCa = new JupyterConnection(base, secret, null, "python3", "", "");
            try (var client = new JupyterServerClient(withoutCa)) {
                try { client.kernelSpecs().get(15, TimeUnit.SECONDS); fail("A private CA must be explicitly trusted"); }
                catch (java.util.concurrent.ExecutionException expected) {
                    assertTrue(expected.getCause() instanceof javax.net.ssl.SSLException);
                }
            }
        }
    }

    private static int size(JupyterServerClient client) throws Exception { return client.kernels().get(15, TimeUnit.SECONDS).size(); }

    private static void awaitClosed(RemoteNotebookKernel kernel) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (kernel.hasOwnedProcesses() && System.nanoTime() < deadline) Thread.sleep(50);
        assertFalse("The owned Jupyter session finishes cleanup", kernel.hasOwnedProcesses());
    }
}
