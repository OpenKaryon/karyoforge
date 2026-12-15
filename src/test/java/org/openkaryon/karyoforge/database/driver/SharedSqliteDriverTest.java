package org.openkaryon.karyoforge.database.driver;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.openkaryon.karyoforge.database.core.DatabaseProblem;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public final class SharedSqliteDriverTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private Path jar;
    private String url;

    @Before public void fixture() throws Exception {
        Path directory = folder.getRoot().toPath();
        jar = Files.copy(Path.of(System.getProperty("karyoforge.database.sqlite.driver")), directory.resolve("driver.jar"));
        url = "jdbc:sqlite:" + directory.resolve("local.db");
    }

    @Test public void closingObserversDoesNotBreakWalWrites() throws Exception {
        var copy = Files.copy(jar, jar.resolveSibling("same.jar"));
        try (var lease = open(); var writer = connect(lease)) {
            prepare(writer);
            writer.setAutoCommit(false);
            for (int i = 1; i <= 3; i++) {
                assertValue(writer, i - 1);
                try (var second = DriverLease.open(List.of(copy), "org.sqlite.JDBC"); var reader = connect(second)) {
                    assertSame(lease.driver(), second.driver());
                    assertNotSame(writer, reader);
                    assertValue(reader, i - 1);
                }
                update(writer, i);
                writer.commit();
            }
            assertValue(writer, 3);
        }
    }

    @Test public void staleWriterMustRollBackBeforeSeeingTheNewValue() throws Exception {
        try (var one = open(); var two = open(); var reader = connect(one); var writer = connect(two)) {
            prepare(writer);
            reader.setAutoCommit(false);
            writer.setAutoCommit(false);
            assertValue(reader, 0);
            update(writer, 41);
            writer.commit();
            var busy = assertThrows(SQLException.class, () -> update(reader, 99));
            assertEquals(5, busy.getErrorCode());
            reader.rollback();
            assertValue(reader, 41);
        }
    }

    @Test public void selectedFileIsMovableAndChangedContentRequiresRestart() throws Exception {
        Driver driver;
        Path moved = jar.resolveSibling("original.jar");
        try (var lease = open()) {
            driver = lease.driver();
            var snapshot = Path.of(driver.getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
            assertFalse(Files.isSameFile(jar, snapshot));
            assertEquals(-1L, Files.mismatch(jar, snapshot));
            Files.move(jar, moved);
        }
        Files.copy(moved, jar);
        try (var lease = open()) {
            assertSame(driver, lease.driver());
        }
        // Change only a timestamp in a local ZIP header. A size-only check must fail this test.
        try (var file = new java.io.RandomAccessFile(jar.toFile(), "rw")) {
            file.seek(10);
            int timestamp = file.readUnsignedByte();
            file.seek(10);
            file.writeByte(timestamp ^ 1);
        }
        var error = assertThrows(DatabaseProblem.class, this::open);
        assertTrue(error.getMessage().contains("restart"));
        assertNull(error.getCause());
        Files.copy(moved, jar, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        try (var lease = open()) {
            assertSame(driver, lease.driver());
        }
    }

    @Test public void simultaneousLeasesCanCloseIndependently() throws Exception {
        try (var workers = Executors.newFixedThreadPool(4); var first = open(); var writer = connect(first)) {
            prepare(writer);
            var results = new ArrayList<Future<Driver>>();
            for (int i = 0; i < 8; i++) {
                results.add(workers.submit(() -> {
                    var lease = open();
                    var driver = lease.driver();
                    try (lease; var reader = connect(lease)) {
                        assertValue(reader, 0);
                    }
                    lease.close();
                    assertThrows(IllegalStateException.class, lease::driver);
                    return driver;
                }));
            }
            for (var result : results) assertSame(first.driver(), result.get(15, TimeUnit.SECONDS));
            assertValue(writer, 0);
        }
    }

    @Test public void isolatedShutdownWaitsForOutstandingLeasesAndDeletesSnapshot() throws Exception {
        var roots = new LinkedHashSet<String>();
        for (var type : List.of(SqliteOwnerLifecycle.class, DriverLease.class)) {
            roots.add(com.intellij.util.PathUtil.getJarPathForClass(type));
        }
        var output = jar.resolveSibling("child.log");
        var child = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", String.join(java.io.File.pathSeparator, roots), SqliteOwnerLifecycle.class.getName(),
                jar.toString(), url).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertTrue(child.waitFor(30, TimeUnit.SECONDS));
            assertEquals(Files.readString(output), 0, child.exitValue());
        } finally {
            if (child.isAlive()) child.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
        }
    }

    private DriverLease open() throws Exception {
        return DriverLease.open(jar, "org.sqlite.JDBC");
    }

    private Connection connect(DriverLease lease) throws SQLException {
        return lease.driver().connect(url, new Properties());
    }

    private static void prepare(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("PRAGMA journal_mode=WAL");
            statement.execute("CREATE TABLE marker(id INTEGER PRIMARY KEY, value INTEGER)");
            statement.execute("INSERT INTO marker VALUES(1,0)");
        }
    }

    private static void update(Connection connection, int value) throws SQLException {
        try (var statement = connection.prepareStatement("UPDATE marker SET value=? WHERE id=1")) {
            statement.setInt(1, value);
            assertEquals(1, statement.executeUpdate());
        }
    }

    private static void assertValue(Connection connection, int expected) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("SELECT value FROM marker")) {
            assertTrue(rows.next());
            assertEquals(expected, rows.getInt(1));
            assertFalse(rows.next());
        }
    }
}
