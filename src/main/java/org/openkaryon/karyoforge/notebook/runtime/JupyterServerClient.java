package org.openkaryon.karyoforge.notebook.runtime;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/** Header authentication, certificate and hostname verification, and no credential-bearing redirects. */
public final class JupyterServerClient implements AutoCloseable {
    private final JupyterConnection connection;
    private final HttpClient http;
    public JupyterServerClient(JupyterConnection connection) {
        this.connection = connection;
        try {
            var builder = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER);
            javax.net.ssl.SSLParameters parameters = new javax.net.ssl.SSLParameters(); parameters.setEndpointIdentificationAlgorithm("HTTPS"); builder.sslParameters(parameters);
            KeyStore trust = null;
            if (connection.certificate() != null) {
                trust = KeyStore.getInstance(KeyStore.getDefaultType()); trust.load(null);
                if (!java.nio.file.Files.isRegularFile(connection.certificate())
                        || java.nio.file.Files.size(connection.certificate()) > 262_144) {
                    throw new IllegalArgumentException("The CA must be a local PEM file of at most 256 KiB.");
                }
                try (var stream = java.nio.file.Files.newInputStream(connection.certificate())) {
                    int i = 0; for (var certificate : CertificateFactory.getInstance("X.509").generateCertificates(stream)) trust.setCertificateEntry("server-ca-" + i++, certificate);
                    if (i == 0) throw new IllegalArgumentException("The selected CA file contains no X.509 certificate.");
                }
            }
            // The IDE can replace SSLContext.getDefault() with a permissive context.
            // Always build this connection's context from verified JVM roots or the explicit CA.
            TrustManagerFactory managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()); managers.init(trust);
            SSLContext ssl = SSLContext.getInstance("TLS"); ssl.init(null, managers.getTrustManagers(), null); builder.sslContext(ssl);
            http = builder.build();
        } catch (Exception failure) { throw new IllegalArgumentException("Cannot load the Jupyter TLS CA certificate. Keep TLS verification enabled and select a valid CA file.", failure); }
    }
    @Override public void close() { http.shutdownNow(); }
    public HttpClient http() { return http; }
    public JupyterConnection connection() { return connection; }
    public URI endpoint(String relative) {
        URI reference;
        try { reference = URI.create(relative); } catch (RuntimeException invalid) { throw new IllegalArgumentException("Invalid relative Jupyter endpoint."); }
        if (reference.isAbsolute() || reference.getRawAuthority() != null || reference.getFragment() != null || reference.getRawPath().startsWith("/") || reference.getRawPath().contains("%") || reference.getRawPath().contains("\\")) throw new IllegalArgumentException("Jupyter endpoints must remain beneath the configured server base URL.");
        for (String part : reference.getPath().split("/")) if (part.equals(".") || part.equals("..")) throw new IllegalArgumentException("Jupyter endpoint traversal is forbidden.");
        URI endpoint = connection.base().resolve(reference).normalize();
        if (!endpoint.getScheme().equals(connection.base().getScheme()) || !endpoint.getAuthority().equals(connection.base().getAuthority()) || !endpoint.getPath().startsWith(connection.base().getPath())) throw new IllegalArgumentException("Jupyter endpoint escapes the configured server base URL.");
        return endpoint;
    }
    public HttpRequest.Builder request(String relative) {
        var builder = HttpRequest.newBuilder(endpoint(relative)).timeout(Duration.ofSeconds(15));
        if (!connection.token().isEmpty()) builder.header("Authorization", "token " + connection.token());
        return builder.header("Accept", "application/json");
    }
    public CompletableFuture<JsonObject> json(String method, String relative, JsonObject body) {
        var builder = request(relative);
        if (body == null) builder.method(method, HttpRequest.BodyPublishers.noBody());
        else builder.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
        var responseFuture = http.sendAsync(builder.build(), info -> new BoundedBytes(4 * 1024 * 1024));
        var boundedFuture = responseFuture.thenApply(response -> response).orTimeout(15, java.util.concurrent.TimeUnit.SECONDS);
        boundedFuture.whenComplete((value, failure) -> { if (failure != null && !responseFuture.isDone()) responseFuture.cancel(true); });
        return boundedFuture.thenApply(response -> {
            try {
                if (response.statusCode() < 200 || response.statusCode() >= 300) throw new IOException("Jupyter request rejected (HTTP " + response.statusCode() + "). Check the URL, token and server permissions.");
                byte[] bytes = response.body();
                if (bytes.length == 0) return new JsonObject();
                var value = JupyterJson.parse(bytes);
                if (value.isJsonObject()) return value.getAsJsonObject();
                JsonObject result = new JsonObject(); result.add("items", value); return result;
            } catch (Exception failure) { throw new java.util.concurrent.CompletionException(failure); }
        });
    }
    public CompletableFuture<List<NotebookKernelSpec>> kernelSpecs() {
        return json("GET", "api/kernelspecs", null).thenApply(value -> {
            List<NotebookKernelSpec> choices = new ArrayList<>();
            if (!value.has("kernelspecs") || !value.get("kernelspecs").isJsonObject()) throw malformed("kernelspec list");
            if (value.getAsJsonObject("kernelspecs").size() > 512) throw malformed("kernelspec list");
            for (var entry : value.getAsJsonObject("kernelspecs").entrySet()) {
                if (entry.getKey().isEmpty() || entry.getKey().length() > 1024 || !entry.getValue().isJsonObject()) throw malformed("kernelspec entry");
                JsonObject kernel = entry.getValue().getAsJsonObject();
                if (!kernel.has("spec") || !kernel.get("spec").isJsonObject()) throw malformed("kernelspec entry");
                JsonObject spec = kernel.getAsJsonObject("spec");
                choices.add(new NotebookKernelSpec(entry.getKey(), metadataString(spec, "display_name", entry.getKey()), metadataString(spec, "language", "")));
            }
            return List.copyOf(choices);
        });
    }
    public CompletableFuture<JsonArray> kernels() {
        return json("GET", "api/kernels", null).thenApply(value -> {
            if (!value.has("items") || !value.get("items").isJsonArray()) throw malformed("kernel list");
            JsonArray kernels = value.getAsJsonArray("items");
            if (kernels.size() > 512) throw malformed("kernel list");
            for (var entry : kernels) {
                if (!entry.isJsonObject()) throw malformed("kernel entry");
                JsonObject kernel = entry.getAsJsonObject();
                String id = metadataString(kernel, "id", ""), name = metadataString(kernel, "name", "");
                if (id.isEmpty() || name.isEmpty()) throw malformed("kernel entry");
                try { JupyterConnection.kernelId(id); } catch (IllegalArgumentException invalid) { throw malformed("kernel entry"); }
            }
            return kernels;
        });
    }
    private static String metadataString(JsonObject value, String key, String fallback) {
        if (!value.has(key)) return fallback;
        var field = value.get(key);
        if (!field.isJsonPrimitive() || !field.getAsJsonPrimitive().isString()) throw malformed("kernel metadata");
        String text = field.getAsString(); if (text.length() > 1024 || text.indexOf('\0') >= 0 || text.indexOf('\r') >= 0 || text.indexOf('\n') >= 0) throw malformed("kernel metadata"); return text;
    }
    private static IllegalStateException malformed(String type) { return new IllegalStateException("The Jupyter server returned a malformed " + type + ". Check its API endpoint or proxy configuration."); }
    public static String string(JsonObject object, String key) { return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString() : ""; }
    private static final class BoundedBytes implements HttpResponse.BodySubscriber<byte[]> {
        private final int limit; private final java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>(); private java.util.concurrent.Flow.Subscription subscription;
        BoundedBytes(int limit) { this.limit = limit; }
        public java.util.concurrent.CompletionStage<byte[]> getBody() { return result; }
        public void onSubscribe(java.util.concurrent.Flow.Subscription subscription) { this.subscription = subscription; subscription.request(1); }
        public void onNext(List<java.nio.ByteBuffer> chunks) {
            for (var chunk : chunks) {
                if ((long) output.size() + chunk.remaining() > limit) { subscription.cancel(); result.completeExceptionally(new IOException("Jupyter response exceeds the 4 MiB REST limit.")); return; }
                byte[] bytes = new byte[chunk.remaining()]; chunk.get(bytes); output.writeBytes(bytes);
            }
            subscription.request(1);
        }
        public void onError(Throwable failure) { result.completeExceptionally(failure); }
        public void onComplete() { result.complete(output.toByteArray()); }
    }
}
