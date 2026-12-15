package org.openkaryon.karyoforge.database.driver;

import org.openkaryon.karyoforge.database.core.DatabaseProblem;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Driver;
import java.util.List;

/** One native SQLite library per process. Connections and transactions belong to callers. */
final class SqliteDriverOwner {
    static final String JDBC = "org.sqlite.JDBC";
    private static PinnedJdbcBundle.Jar identity;
    private static PinnedJdbcBundle bundle;
    private static DriverLease owner;
    private static int borrowers;
    private static boolean stopping;
    private static boolean registered;

    private SqliteDriverOwner() {}

    static synchronized DriverLease acquire(Path selected) throws IOException {
        if (stopping) throw new DatabaseProblem("The SQLite runtime is closing.");
        if (owner == null) {
            // A failed cleanup stays reachable and blocks another load until it succeeds.
            cleanup();
            var candidate = PinnedJdbcBundle.identify(selected, "sqlite.jar");
            if (!registered) {
                Runtime.getRuntime().addShutdownHook(new Thread(SqliteDriverOwner::atExit, "KaryoForge SQLite shutdown"));
                registered = true;
            }
            bundle = PinnedJdbcBundle.open(selected, List.of(candidate));
            try {
                owner = DriverLease.load(bundle.paths(), JDBC);
                identity = candidate;
            } catch (IOException | RuntimeException failure) {
                try {
                    cleanup();
                } catch (IOException secondary) {
                    failure.addSuppressed(secondary);
                }
                throw failure;
            }
        } else {
            try {
                PinnedJdbcBundle.verify(selected, identity);
            } catch (IOException different) {
                throw new DatabaseProblem("Select the original SQLite driver or restart KaryoForge to change versions.");
            }
        }
        borrowers++;
        return DriverLease.borrowSqlite(owner.driver());
    }

    static synchronized void release(Driver driver) throws IOException {
        if (owner == null || borrowers <= 0 || owner.driver() != driver) throw new IOException("Unknown SQLite lease.");
        borrowers--;
        if (stopping && borrowers == 0) cleanup();
    }

    static synchronized void shutdown() throws IOException {
        stopping = true;
        if (borrowers == 0) cleanup();
    }

    private static void atExit() {
        try {
            shutdown();
        } catch (IOException ignored) {
            // The process is exiting. Never remove unrelated files to force deletion.
        }
    }

    private static void cleanup() throws IOException {
        if (owner != null) {
            owner.close();
            owner = null;
        }
        if (bundle != null) {
            bundle.close();
            bundle = null;
        }
    }
}
