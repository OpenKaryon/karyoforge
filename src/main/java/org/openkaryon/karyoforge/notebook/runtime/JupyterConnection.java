package org.openkaryon.karyoforge.notebook.runtime;

import java.net.URI;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;

/** Live credentials are never notebook metadata or workspace state. */
public final class JupyterConnection {
    private final URI base;
    private final String token;
    private final Path certificate;
    private final String kernelName;
    private final String existingKernelId;
    private final String serverPath;

    public JupyterConnection(String url, String token, Path certificate, String kernelName, String existingKernelId, String serverPath) {
        URI input;
        try {
            String address = Objects.requireNonNull(url).trim();
            if (address.length() > 4096) throw new IllegalArgumentException();
            input = URI.create(address);
        }
        catch (RuntimeException invalid) { throw new IllegalArgumentException("Enter a valid Jupyter server URL."); }
        String scheme = input.getScheme() == null ? "" : input.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("https") && !scheme.equals("http")) throw new IllegalArgumentException("Jupyter URL must use https, or http on localhost.");
        if (input.getHost() == null || input.getPort() == 0 || input.getPort() > 65535
                || input.getUserInfo() != null || input.getRawQuery() != null || input.getFragment() != null)
            throw new IllegalArgumentException("Use the server base URL without a password, token query or fragment. Enter its token separately.");
        String host = input.getHost().toLowerCase(Locale.ROOT);
        if (scheme.equals("http") && !host.equals("localhost") && !host.equals("127.0.0.1") && !host.equals("::1") && !host.equals("[::1]"))
            throw new IllegalArgumentException("Remote Jupyter connections require HTTPS. Use an authenticated HTTPS server or a localhost tunnel.");
        String path = input.getPath();
        if (path == null || path.isEmpty()) path = "/";
        if (input.getRawPath() != null && (input.getRawPath().contains("%") || path.contains("\\"))) throw new IllegalArgumentException("Use an unescaped Jupyter base path.");
        for (String part : path.split("/")) if (part.equals(".") || part.equals("..")) throw new IllegalArgumentException("Jupyter base path cannot contain traversal segments.");
        if (!path.endsWith("/")) path += "/";
        try { base = new URI(scheme, null, input.getHost(), input.getPort(), path, null, null); }
        catch (Exception invalid) { throw new IllegalArgumentException("Invalid Jupyter server URL."); }
        this.token = token == null ? "" : token;
        if (this.token.length() > 4096 || this.token.chars().anyMatch(character -> character <= 32 || character >= 127))
            throw new IllegalArgumentException("Invalid Jupyter authentication token.");
        this.certificate = certificate;
        this.kernelName = value(kernelName, "python3");
        this.existingKernelId = value(existingKernelId, "");
        if (!this.existingKernelId.isEmpty()) kernelId(this.existingKernelId);
        this.serverPath = value(serverPath, "").replace('\\', '/');
        if (this.serverPath.startsWith("/") || this.serverPath.contains(":")) throw new IllegalArgumentException("Server working directory must be relative to the Jupyter server root.");
        for (String part : this.serverPath.split("/")) if (part.equals("..")) throw new IllegalArgumentException("Server working directory cannot escape the server root.");
    }
    private static String value(String value, String fallback) {
        String result = value == null || value.isBlank() ? fallback : value.trim();
        if (result.length() > 1024 || result.indexOf('\0') >= 0 || result.indexOf('\r') >= 0 || result.indexOf('\n') >= 0) throw new IllegalArgumentException("Invalid Jupyter connection field.");
        return result;
    }
    public URI base() { return base; }
    static String kernelId(String id) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,200}")) throw new IllegalArgumentException("Invalid Jupyter kernel ID.");
        return id;
    }
    public String token() { return token; }
    public Path certificate() { return certificate; }
    public String kernelName() { return kernelName; }
    public String existingKernelId() { return existingKernelId; }
    public String serverPath() { return serverPath; }
    public boolean ownsKernel() { return existingKernelId.isBlank(); }
    public JupyterConnection select(String kernelName, String existingId, String path) { return new JupyterConnection(base.toString(), token, certificate, kernelName, existingId, path); }
    @Override public String toString() { return base.toString(); }
}
