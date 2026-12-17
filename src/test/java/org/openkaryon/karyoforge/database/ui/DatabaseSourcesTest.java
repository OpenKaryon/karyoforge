package org.openkaryon.karyoforge.database.ui;

import org.junit.Test;
import org.openkaryon.karyoforge.database.core.MysqlSource;
import org.openkaryon.karyoforge.database.core.PostgresqlSource;
import org.openkaryon.karyoforge.database.core.SqliteSource;

import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public final class DatabaseSourcesTest {
    @Test public void ambiguousProfilesCannotRedirectAnExistingSqlBinding() {
        var profiles = new DatabaseSources();
        Path root = Path.of("").toAbsolutePath();
        var first = new SqliteSource("A", root.resolve("a.db"), root.resolve("driver.jar"));
        var other = new SqliteSource("B", root.resolve("b.db"), first.driver());
        var id = profiles.save(null, first);
        profiles.save(null, other);
        var keep = profiles.save(null, first);
        var damaged = profiles.getState();
        damaged.entries.get(1).id = id;
        damaged.entries.add(damaged.entries.getFirst());
        profiles.loadState(damaged);
        assertEquals(List.of(new DatabaseSources.Profile(keep, first)), profiles.profiles());
        assertEquals(4, profiles.getState().entries.size());
        profiles.loadState(profiles.getState());
        assertEquals(List.of(new DatabaseSources.Profile(keep, first)), profiles.profiles());
        var shortened = profiles.getState();
        shortened.entries.getFirst().id = "1-1-1-1-1";
        profiles.loadState(shortened);
        assertEquals(List.of(), profiles.profiles());
    }

    @Test public void remoteMysqlProfilesRequireAnExplicitCaAndOneHost() {
        Path root = Path.of("").toAbsolutePath();
        var driver = root.resolve("driver.jar");
        var ca = root.resolve("ca.pem");
        var mysql = MysqlSource.Variant.MYSQL;
        var valid = new MysqlSource("A", "lab.example", 3306, "demo", "user", driver, false, mysql, ca);
        assertEquals("lab.example", valid.host());
        assertThrows(IllegalArgumentException.class, () -> new MysqlSource("A", valid.host(), 3306, "demo", "user", driver, false));
        for (String invalid : List.of("lab,other", "lab:3306", "user@lab", "lab?sslMode=DISABLED", "lab/path")) {
            assertThrows(IllegalArgumentException.class, () ->
                    new MysqlSource("A", invalid, 3306, "demo", "user", driver, false, mysql, ca));
        }
        assertThrows(IllegalArgumentException.class, () ->
                new MysqlSource("A", "localhost", 3306, "demo", "user", driver, false, MysqlSource.Variant.MARIADB, ca));
        var sources = new DatabaseSources();
        sources.save(null, valid);
        var state = sources.getState();
        state.entries.getFirst().caFile = null;
        sources.loadState(state);
        assertEquals(List.of(), sources.profiles());
    }

    @Test public void persistenceRoundTripsPathsWithoutLoadingDriversOrCreatingFiles() {
        var original = new DatabaseSources();
        Path root = Path.of("").toAbsolutePath();
        var source = new SqliteSource("Passive", root.resolve("missing.db"), root.resolve("missing.jar"));
        String id = original.save(null, source);
        var writable = new SqliteSource("Writable", root.resolve("other.db"), source.driver(), true);
        String writableId = original.save(null, writable);
        var postgres = new PostgresqlSource("Postgres", "localhost", 5432, "local db", "db user", source.driver(), false);
        String pgId = original.save(null, postgres);
        var snapshot = original.getState();
        var malformed = new DatabaseSources.Entry();
        malformed.id = "invalid";
        snapshot.entries.add(malformed);
        var restored = new DatabaseSources();
        restored.loadState(snapshot);

        assertEquals(List.of(new DatabaseSources.Profile(id, source), new DatabaseSources.Profile(writableId, writable),
                new DatabaseSources.Profile(pgId, postgres)), restored.profiles());
        restored.remove(id);
        restored.remove(writableId);
        restored.remove(pgId);
        assertEquals(List.of(), restored.getState().entries);
    }
}
