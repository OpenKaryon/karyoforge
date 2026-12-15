package org.openkaryon.karyoforge.database.driver;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Driver;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.jar.Attributes;
import java.util.jar.JarFile;

/** Loads an explicit trusted driver without adding it to the IDE classpath. */
public final class DriverLease implements AutoCloseable {
    private static final String BRIDGE = DriverRegistration.class.getName();
    private static final String FORWARD_SOCKET = ForwardSocketFactory.class.getName();
    private final Loader loader;
    private final Class<?> registration;
    private final Driver driver;
    private volatile boolean closed;

    private DriverLease(Loader loader, Class<?> registration, Driver driver) {
        this.loader = loader;
        this.registration = registration;
        this.driver = driver;
    }

    public static DriverLease open(Path path, String driverClass) throws IOException {
        return open(List.of(path), driverClass);
    }

    public static DriverLease open(List<Path> paths, String driverClass) throws IOException {
        if (SqliteDriverOwner.JDBC.equals(driverClass)) {
            if (paths.size() != 1) throw new IOException("Choose one SQLite driver JAR.");
            return SqliteDriverOwner.acquire(checkedJar(paths.getFirst()));
        }
        return load(paths, driverClass);
    }

    static DriverLease borrowSqlite(Driver driver) {
        return new DriverLease(null, null, driver);
    }

    static DriverLease load(List<Path> paths, String driverClass) throws IOException {
        var jars = new ArrayList<URL>();
        var unique = new HashSet<Path>();
        for (Path path : paths) {
            Path file = checkedJar(path);
            if (!unique.add(file)) throw new IOException("A JDBC bundle cannot contain duplicate JARs.");
            jars.add(file.toUri().toURL());
        }
        if (jars.isEmpty()) throw new IOException("Choose a JDBC driver JAR.");
        var loader = SqliteDriverOwner.JDBC.equals(driverClass)
                ? new SqliteLoader(jars.getFirst()) : new Loader(jars.toArray(URL[]::new));
        try {
            Class<?> bridge = loader.loadClass(BRIDGE);
            Driver driver = (Driver) bridge.getMethod("create", String.class).invoke(null, driverClass);
            return new DriverLease(loader, bridge, driver);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            loader.close();
            throw new IOException("The selected JDBC driver could not be loaded.");
        }
    }

    private static Path checkedJar(Path path) throws IOException {
        Path file = path.toRealPath();
        if (!Files.isRegularFile(file) || !file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
            throw new IOException("Choose an existing JDBC driver JAR.");
        }
        try (var jar = new JarFile(file.toFile())) {
            var manifest = jar.getManifest();
            if (manifest != null && manifest.getMainAttributes().getValue(Attributes.Name.CLASS_PATH) != null) {
                throw new IOException("The driver JAR must not declare an implicit classpath.");
            }
        }
        return file;
    }

    public Driver driver() {
        if (closed) throw new IllegalStateException("The driver lease is closed.");
        return driver;
    }

    @Override public synchronized void close() throws IOException {
        if (closed) return;
        if (loader == null) {
            closed = true;
            SqliteDriverOwner.release(driver);
            return;
        }
        try {
            registration.getMethod("shutdown", String.class).invoke(null, driver.getClass().getName());
            registration.getMethod("clear").invoke(null);
        } catch (ReflectiveOperationException | LinkageError failure) {
            throw new IOException("The driver registrations could not be released.");
        }
        loader.close();
        closed = true;
    }

    /** Keep native resources out of the global jar URL cache, even for direct URL.openStream calls. */
    private static final class SqliteLoader extends Loader {
        private final JarFile resources;

        private SqliteLoader(URL jar) throws IOException {
            super(new URL[]{jar});
            try {
                resources = new JarFile(Path.of(jar.toURI()).toFile());
            } catch (java.net.URISyntaxException badPath) {
                throw new IOException("Invalid SQLite resource path.");
            }
        }

        @Override public URL findResource(String name) {
            var resource = super.findResource(name);
            if (resource == null) return null;
            try {
                return URL.of(resource.toURI(), new java.net.URLStreamHandler() {
                    @Override protected java.net.URLConnection openConnection(URL url) throws IOException {
                        return new java.net.JarURLConnection(url) {
                            { setUseCaches(false); }
                            @Override public void connect() { connected = true; }
                            @Override public JarFile getJarFile() { return resources; }
                            @Override public java.io.InputStream getInputStream() throws IOException {
                                var entry = resources.getJarEntry(getEntryName());
                                if (entry == null) throw new java.io.FileNotFoundException(name);
                                return resources.getInputStream(entry);
                            }
                        };
                    }
                });
            } catch (IOException | java.net.URISyntaxException invalid) {
                throw new IllegalStateException("Invalid SQLite resource URL.");
            }
        }

        @Override public java.util.Enumeration<URL> findResources(String name) {
            var resource = findResource(name);
            return java.util.Collections.enumeration(resource == null ? List.of() : List.of(resource));
        }

        @Override public void close() throws IOException {
            try (resources) {
                super.close();
            }
        }
    }

    private static class Loader extends URLClassLoader {
        private Loader(URL[] jars) {
            super(jars, ClassLoader.getPlatformClassLoader());
        }

        @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
            if (!name.equals(BRIDGE) && !name.equals(FORWARD_SOCKET)) return super.findClass(name);
            String classFile = name.substring(name.lastIndexOf('.') + 1) + ".class";
            try (var source = DriverLease.class.getResourceAsStream(classFile)) {
                if (source == null) throw new ClassNotFoundException(name);
                byte[] bytes = source.readAllBytes();
                return defineClass(name, bytes, 0, bytes.length);
            } catch (IOException error) {
                throw new ClassNotFoundException(name, error);
            }
        }
    }
}
