package org.openkaryon.karyoforge.notebook.runtime;

import com.google.gson.JsonObject;
import junit.framework.TestCase;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

public final class NotebookRemoteWidgetTest extends TestCase {
    public void testAttachedClientDiscoversModelsAndRunsCallbacksOverAuthenticatedChannels() throws Exception {
        String url = System.getenv("KARYOFORGE_JUPYTER_TEST_URL");
        String token = System.getenv("KARYOFORGE_JUPYTER_TEST_TOKEN");
        String ca = System.getenv("KARYOFORGE_JUPYTER_TEST_CA");
        var connection = new JupyterConnection(url, token, ca == null ? null : Path.of(ca), "python3", "", "");
        try (var client = new JupyterServerClient(connection); var owner = new RemoteNotebookKernel(connection)) {
            owner.start();
            String kernelId = client.kernels().get(15, TimeUnit.SECONDS).get(0).getAsJsonObject().get("id").getAsString();
            var created = owner.execute("""
                    import ipywidgets as w
                    from IPython.display import display
                    value = w.IntSlider(value=2)
                    button = w.Button()
                    output = w.Output()
                    binary = w.Image(value=b'widget-binary')
                    def callback(event):
                        with output:
                            print('kernel callback', value.value)
                    button.on_click(callback)
                    display(w.VBox([value, button, output, binary]))
                    """);
            assertEquals("ok", created.status());
            assertTrue(created.outputs().toString().contains("application/vnd.jupyter.widget-view+json"));
            var originalEvents = new ArrayList<NotebookKernelSession.WidgetEvent>();
            assertNotNull(await(owner, originalEvents, event -> event.data().toString().contains("d2lkZ2V0LWJpbmFyeQ==")));

            try (var attached = new RemoteNotebookKernel(connection.select("python3", kernelId, ""))) {
                attached.start();
                var recovered = new ArrayList<NotebookKernelSession.WidgetEvent>();
                String slider = id(await(attached, recovered, event -> isModel(event, "IntSliderModel")));
                String button = id(await(attached, recovered, event -> isModel(event, "ButtonModel")));
                assertTrue(recovered.stream().anyMatch(event -> event.data().toString().contains("request_state"))
                        || recovered.stream().anyMatch(event -> event.type().equals("comm_msg")));
                var update = new JsonObject();
                var state = new JsonObject();
                state.addProperty("value", 17);
                update.addProperty("method", "update");
                update.add("state", state);
                request(attached, recovered, slider, update);

                var custom = new JsonObject();
                custom.addProperty("method", "custom");
                var click = new JsonObject();
                click.addProperty("event", "click");
                custom.add("content", click);
                request(attached, recovered, button, custom);
                assertNotNull(await(attached, recovered, event -> event.type().equals("output")
                        && event.data().toString().contains("kernel callback 17")));
            }
            assertTrue(owner.execute("print(value.value)").outputs().toString().contains("17"));
        }
    }

    private static boolean isModel(NotebookKernelSession.WidgetEvent event, String type) {
        var data = NotebookWidgetTransport.object(NotebookWidgetTransport.object(event.data(), "content"), "data");
        return type.equals(NotebookWidgetTransport.string(NotebookWidgetTransport.object(data, "state"), "_model_name"));
    }

    private static String id(NotebookKernelSession.WidgetEvent event) {
        return NotebookWidgetTransport.string(NotebookWidgetTransport.object(event.data(), "content"), "comm_id");
    }

    private static void request(RemoteNotebookKernel kernel, ArrayList<NotebookKernelSession.WidgetEvent> history,
                                String id, JsonObject data) throws Exception {
        String request = UUID.randomUUID().toString();
        assertTrue(kernel.sendWidget(request, id, data));
        await(kernel, history, event -> event.type().equals("done") && request.equals(event.data().get("request").getAsString()));
    }

    private static NotebookKernelSession.WidgetEvent await(RemoteNotebookKernel kernel,
            ArrayList<NotebookKernelSession.WidgetEvent> history, Predicate<NotebookKernelSession.WidgetEvent> match) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        do {
            history.addAll(kernel.drainWidgets());
            for (var event : history) if (match.test(event)) return event;
            if (kernel.isClosed()) fail("The widget kernel closed before the expected event");
            Thread.sleep(25);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("No matching widget event among " + history.stream().map(NotebookKernelSession.WidgetEvent::type).toList());
    }
}
