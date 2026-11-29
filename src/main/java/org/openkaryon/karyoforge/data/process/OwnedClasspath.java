package org.openkaryon.karyoforge.data.process;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;

/** Resolves local owned code without opening resource connections or reading ambient classpaths. */
public final class OwnedClasspath {
    private OwnedClasspath() {}
    public static String build(Class<?> main, List<Class<?>> dependencies) throws IOException {
        var paths = new LinkedHashSet<Path>();
        paths.add(location(main)); paths.add(location(OwnedJavaProcess.class));
        for (Class<?> dependency : dependencies) paths.add(location(dependency));
        for (Path path : paths) if (path.toString().indexOf(File.pathSeparatorChar) >= 0) throw new IOException("The decoder code path contains a classpath separator.");
        return String.join(File.pathSeparator, paths.stream().map(Path::toString).toList());
    }
    public static Path location(Class<?> type) throws IOException {
        var domain = type.getProtectionDomain();
        var source = domain == null ? null : domain.getCodeSource();
        URL code = source == null ? null : source.getLocation();
        if (code != null && code.getProtocol().equals("file")) {
            try { return existing(local(code.toURI())); }
            catch (URISyntaxException | IllegalArgumentException invalid) { throw new IOException("Invalid local decoder code-source URI.", invalid); }
        }
        String name = type.getName().replace('.', '/') + ".class";
        URL resource = type.getResource('/' + name);
        if (resource == null) throw new IOException("The owned decoder class resource is unavailable.");
        return resourceLocation(resource, name);
    }
    public static Path resourceLocation(URL resource, String name) throws IOException {
        try {
            var uri = resource.toURI();
            Path path;
            if (uri.getScheme().equals("jar")) {
                String spec = uri.getRawSchemeSpecificPart();
                int delimiter = spec.lastIndexOf("!/");
                if (uri.getRawFragment() != null || delimiter < 1 || spec.indexOf("!/") != delimiter) throw new IOException("Invalid or nested decoder JAR resource.");
                var entry = new URI("file:/" + spec.substring(delimiter + 2));
                if (entry.getRawQuery() != null || entry.getRawFragment() != null || !('/' + name).equals(entry.getPath())) throw new IOException("The decoder JAR resource does not match its class.");
                path = local(new URI(spec.substring(0, delimiter)));
            } else if (uri.getScheme().equals("file")) {
                Path file = local(uri);
                if (!file.endsWith(Path.of(name))) throw new IOException("Invalid decoder class-resource suffix.");
                path = file;
                for (String ignored : name.split("/")) path = path == null ? null : path.getParent();
                if (path == null) throw new IOException("The decoder class-resource root is unavailable.");
            } else throw new IOException("The decoder resource must identify a local file or JAR.");
            return existing(path);
        } catch (URISyntaxException | IllegalArgumentException invalid) { throw new IOException("Invalid local decoder resource URI.", invalid); }
    }
    private static Path local(URI uri) throws IOException {
        if (!"file".equals(uri.getScheme()) || uri.isOpaque() || uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getRawAuthority() != null && !uri.getRawAuthority().isEmpty()) throw new IOException("Decoder code must identify an absolute local file.");
        Path path = Path.of(uri);
        if (!path.isAbsolute()) throw new IOException("Relative decoder code paths are not supported.");
        for (Path segment : path) if (segment.toString().equals("..") || segment.toString().equals(".")) throw new IOException("Decoder resource path traversal is not supported.");
        return path;
    }
    private static Path existing(Path path) throws IOException {
        if (!Files.isDirectory(path) && !Files.isRegularFile(path)) throw new IOException("The owned decoder code location is missing.");
        return path.toAbsolutePath();
    }
}
