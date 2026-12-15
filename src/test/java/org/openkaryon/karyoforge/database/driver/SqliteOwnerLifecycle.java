package org.openkaryon.karyoforge.database.driver;

import org.openkaryon.karyoforge.database.core.DatabaseProblem;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Terminal shutdown runs in a separate JVM so other suites can still use SQLite. */
public final class SqliteOwnerLifecycle {
    public static void main(String[] args) throws Exception {
        var jar = Path.of(args[0]);
        var first = DriverLease.open(jar, "org.sqlite.JDBC");
        var second = DriverLease.open(jar, "org.sqlite.JDBC");
        if (first.driver() != second.driver()) throw new AssertionError("Multiple native owners");
        var snapshot = Path.of(first.driver().getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
        try (var database = first.driver().connect(args[1], new Properties()); var statement = database.createStatement()) {
            statement.execute("CREATE TABLE lifecycle(id INTEGER)");
        }
        SqliteDriverOwner.shutdown();
        try {
            DriverLease.open(jar, "org.sqlite.JDBC");
            throw new AssertionError("Borrowed during shutdown");
        } catch (DatabaseProblem expected) {
            // Terminal state.
        }
        first.close();
        first.close();
        if (!Files.exists(snapshot)) throw new AssertionError("Released an active driver");
        second.close();
        if (Files.exists(snapshot.getParent())) throw new AssertionError("Snapshot still present");
        SqliteDriverOwner.shutdown();
    }
}
