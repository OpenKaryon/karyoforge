package org.openkaryon.karyoforge.database.core;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.openkaryon.karyoforge.database.driver.DriverLease;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public final class SqliteJdbcSessionTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    @Test public void opensRealFileAndPagesTypedReadOnlyResults() throws Exception {
        var source = fixture();
        byte[] original = Files.readAllBytes(source.database());
        try (var session = new JdbcSession(source)) {
            session.connect();
            var schema = session.schema();
            assertEquals(List.of("measure \"sample", "sample_view"), schema.stream().map(JdbcSession.SchemaObject::name).toList());
            assertEquals("SELECT * FROM main.\"measure \"\"sample\"", schema.getFirst().selectSql());
            var first = query(session, schema.getFirst().selectSql() + " ORDER BY id", new QueryRequest());
            assertEquals(200, first.rows().size());
            assertEquals(1, first.page());
            assertTrue(first.hasNext());
            assertEquals(new QueryPage.Cell(QueryPage.Cell.Kind.INTEGER, "9223372036854775807", false),
                    first.rows().getFirst().cells().get(1));
            assertEquals(new QueryPage.Cell(QueryPage.Cell.Kind.TEXT, "", false), first.rows().getFirst().cells().get(2));
            assertEquals(new QueryPage.Cell(QueryPage.Cell.Kind.NULL, null, false), first.rows().get(1).cells().get(2));
            assertEquals(QueryPage.Cell.Kind.TEXT, first.rows().get(1).cells().get(1).kind());

            var last = session.next(new QueryRequest());
            assertEquals(2, last.page());
            assertEquals(5, last.rows().size());
            assertEquals("201", last.rows().getFirst().cells().getFirst().value());
            assertEquals(205, last.totalRows());
            assertFalse(last.hasNext());
            assertThrows(DatabaseProblem.class, () -> session.next(new QueryRequest()));
        }
        assertArrayEquals(original, Files.readAllBytes(source.database()));
        // On Windows, a retained driver resource handle prevents this rename.
        Files.move(source.driver(), source.driver().resolveSibling("released-driver.jar"));
    }

    @Test public void enforcesReadOnlyModeAndSingleStatementScope() throws Exception {
        var source = fixture();
        try (var session = new JdbcSession(source)) {
            session.connect();
            assertThrows(IllegalArgumentException.class, () -> query(session, "SELECT 1; SELECT 2", new QueryRequest()));
            assertThrows(IllegalArgumentException.class, () -> query(session, "PRAGMA query_only = OFF", new QueryRequest()));
            assertThrows(DatabaseProblem.class, () -> query(session,
                    "WITH chosen AS (SELECT 1) DELETE FROM \"measure \"\"sample\" WHERE id IN (SELECT * FROM chosen) RETURNING id",
                    new QueryRequest()));
            var result = query(session, "-- leading comment\n SELECT 'x;''y' AS value; /* trailing comment */", new QueryRequest());
            assertEquals("x;'y", result.rows().getFirst().cells().getFirst().value());
        }
        var absent = source.database().resolveSibling("not-created.db");
        try (var invalid = new JdbcSession(new SqliteSource("Missing", absent, source.driver()))) {
            assertThrows(DatabaseProblem.class, invalid::connect);
        }
        assertFalse(Files.exists(absent));
    }

    @Test public void boundsDetachedTextAndBlobWithoutChangingExactScalars() throws Exception {
        try (var session = new JdbcSession(fixture())) {
            session.connect();
            var page = query(session, "SELECT hex(zeroblob(9000)) AS text_value, zeroblob(9000) AS blob_value, " +
                    "9223372036854775807 AS exact_value", new QueryRequest());
            var cells = page.rows().getFirst().cells();
            assertEquals(QueryPage.Cell.Kind.TEXT, cells.get(0).kind());
            assertEquals(QueryPage.Cell.Kind.BINARY, cells.get(1).kind());
            for (var cell : cells.subList(0, 2)) {
                assertEquals(16_384, cell.value().length());
                assertTrue(cell.clipped());
            }
            assertEquals("9223372036854775807", cells.get(2).value());
            assertFalse(cells.get(2).clipped());
        }
    }

    @Test public void stopInterruptsAnOwnedSqliteStatementAndDoesNotReachTheNextRequest() throws Exception {
        try (var session = new JdbcSession(fixture())) {
            session.connect();
            var request = new QueryRequest();
            var work = new FutureTask<>(() -> assertThrows(DatabaseProblem.class, () -> query(session, """
                    WITH RECURSIVE countup(n) AS (
                      SELECT 1 UNION ALL SELECT n+1 FROM countup WHERE n < 1000000000
                    )
                    SELECT sum(n) FROM countup
                    """, request)));
            Thread query = Thread.ofPlatform().daemon().name("owned SQLite acceptance query").start(work);
            try {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (System.nanoTime() < deadline && !work.isDone() && !inDriver(query)) Thread.sleep(10);
                assertTrue("The real SQLite request entered its driver before Stop", inDriver(query));
            } finally {
                request.stop();
                query.join(10_000);
            }
            assertFalse("The owned statement must settle after Stop", query.isAlive());
            assertEquals("Database request stopped.", work.get(2, TimeUnit.SECONDS).getMessage());
            request.stop();
            assertEquals("42", query(session, "SELECT 42", new QueryRequest()).rows().getFirst().cells().getFirst().value());
        }
    }

    @Test public void bindsTypedAndRepeatedSqliteValuesWithoutInterpolatingText() throws Exception {
        try (var session = new JdbcSession(fixture())) {
            session.connect();
            var query = SqlText.compile("SELECT :n, :payload, :n, :missing, :truth, :decimal, :day, :time, :stamp");
            String text = "O'Reilly; SELECT 2";
            var bound = new java.util.HashMap<String, SqlValue>();
            bound.put("n", SqlValue.of(SqlValue.Type.INTEGER, "9223372036854775807", false));
            bound.put("payload", SqlValue.of(SqlValue.Type.TEXT, text, false));
            bound.put("missing", SqlValue.of(SqlValue.Type.TEXT, "", true));
            bound.put("truth", SqlValue.of(SqlValue.Type.BOOLEAN, "true", false));
            bound.put("decimal", SqlValue.of(SqlValue.Type.DECIMAL, "1234567890123456789.000001", false));
            bound.put("day", SqlValue.of(SqlValue.Type.DATE, "2026-11-25", false));
            bound.put("time", SqlValue.of(SqlValue.Type.TIME, "09:30:02", false));
            bound.put("stamp", SqlValue.of(SqlValue.Type.TIMESTAMP, "2026-11-25 09:30:02", false));
            var row = ((QueryPage) session.execute(query, bound, new QueryRequest())).rows().getFirst().cells();
            assertEquals("9223372036854775807", row.get(0).value());
            assertEquals(text, row.get(1).value());
            assertEquals(row.get(0), row.get(2));
            assertEquals(QueryPage.Cell.Kind.NULL, row.get(3).kind());
            assertEquals("1", row.get(4).value());
            assertEquals("1234567890123456789.000001", row.get(5).value());
            assertEquals("2026-11-25", row.get(6).value());
            assertEquals("09:30:02", row.get(7).value());
            assertEquals("2026-11-25T09:30:02", row.get(8).value());

            var position = SqlText.compile("SELECT ? AS bound");
            var empty = SqlValue.of(SqlValue.Type.TEXT, "", false);
            assertEquals("", ((QueryPage) session.execute(position, java.util.Map.of("1", empty), new QueryRequest()))
                    .rows().getFirst().cells().getFirst().value());
            assertThrows(IllegalArgumentException.class, () -> session.execute(position, java.util.Map.of(), new QueryRequest()));
        }
    }

    @Test public void commitsAndRollsBackChangesOnTheOwnedFile() throws Exception {
        var source = fixture();
        var writable = new SqliteSource(source.name(), source.database(), source.driver(), true);
        try (var session = new JdbcSession(writable)) {
            session.connect();
            assertEquals(new SqlResult.UpdateCount(1), run(session, "INSERT INTO \"measure \"\"sample\" VALUES (206, 'pending', '')"));
            assertEquals("206", scalar(session, "SELECT count(*) FROM \"measure \"\"sample\""));
            assertEquals("205", committedRows(source));

            assertThrows(DatabaseProblem.class, () -> run(session, "INSERT INTO \"measure \"\"sample\" VALUES (1, NULL, NULL)"));
            assertEquals("206", scalar(session, "SELECT count(*) FROM \"measure \"\"sample\""));
            for (String managed : List.of("COMMIT", "ROLLBACK", "ATTACH DATABASE ':memory:' AS other", "PRAGMA query_only=ON")) {
                assertThrows(managed, IllegalArgumentException.class, () -> run(session, managed));
            }

            session.finishTransaction(false);
            assertEquals("205", scalar(session, "SELECT count(*) FROM \"measure \"\"sample\""));
            assertEquals(new SqlResult.UpdateCount(1), run(session, "INSERT INTO \"measure \"\"sample\" VALUES (206, 'kept', '')"));
            session.finishTransaction(true);
            assertEquals("206", committedRows(source));

            var retained = (QueryPage) run(session, "SELECT * FROM \"measure \"\"sample\"");
            assertTrue(retained.hasNext());
            session.finishTransaction(false);
            assertThrows(DatabaseProblem.class, () -> session.next(new QueryRequest()));
            run(session, "DELETE FROM \"measure \"\"sample\" WHERE id <= 2");
            assertEquals("204", scalar(session, "SELECT count(*) FROM \"measure \"\"sample\""));
        }
        assertEquals("206", committedRows(source));
    }

    @Test(timeout = 15_000) public void expiresAnOwnedSqliteQueryAndRunsTheNextRequest() throws Exception {
        try (var session = new JdbcSession(fixture(), ResultLimits.DEFAULT, new DatabaseTimeouts(5, 1))) {
            session.connect();
            var expired = assertThrows(DatabaseProblem.class, () -> query(session, """
                    WITH RECURSIVE countup(n) AS (
                      SELECT 1 UNION ALL SELECT n+1 FROM countup WHERE n < 1000000000
                    )
                    SELECT sum(n) FROM countup
                    """, new QueryRequest()));
            assertEquals("Database request exceeded its query timeout.", expired.getMessage());
            assertEquals("42", scalar(session, "SELECT 42"));
        }
    }

    @Test public void appliesProfileResultLimitsToQueriesCatalogsAndTableSnapshots() throws Exception {
        var source = fixture();
        var writable = new SqliteSource(source.name(), source.database(), source.driver(), true);
        var limits = new ResultLimits(3, 5, 1024, 3, 3, 1);
        try (var session = new JdbcSession(writable, limits)) {
            session.connect();
            assertEquals(1, session.schema().size());
            var table = session.schema().getFirst();
            var first = query(session, "SELECT CAST(id AS TEXT) || '-test' FROM " + table.qualified() + " ORDER BY id",
                    new QueryRequest());
            assertEquals(3, first.rows().size());
            assertTrue(first.hasNext());
            assertEquals(new QueryPage.Cell(QueryPage.Cell.Kind.TEXT, "1-t", true), first.rows().getFirst().cells().getFirst());
            var last = session.next(new QueryRequest());
            assertEquals(2, last.rows().size());
            assertEquals(5, last.totalRows());
            assertFalse(last.hasNext());
            assertTrue(last.notice().contains("5 rows"));
            assertThrows(DatabaseProblem.class, () -> query(session, "SELECT 1, 2, 3, 4", new QueryRequest()));

            var tablePage = session.openTable(table, new QueryRequest());
            assertEquals(3, tablePage.data().rows().size());
            assertFalse(tablePage.rowProtection(0).isEmpty());
        }
    }

    @Test public void stopsBetweenPagesWhileKeepingDetachedRowsAndPendingChanges() throws Exception {
        var source = fixture();
        var writable = new SqliteSource(source.name(), source.database(), source.driver(), true);
        try (var session = new JdbcSession(writable)) {
            session.connect();
            var table = session.schema().getFirst();
            run(session, "INSERT INTO " + table.qualified() + " VALUES (206, 'pending', NULL)");
            var page = query(session, table.selectSql() + " ORDER BY id", new QueryRequest());
            assertTrue(page.hasNext());
            assertTrue(session.stopPaging());
            assertFalse(session.stopPaging());
            assertEquals("1", page.rows().getFirst().cells().getFirst().value());
            assertThrows(DatabaseProblem.class, () -> session.next(new QueryRequest()));
            assertEquals("206", scalar(session, "SELECT count(*) FROM " + table.qualified()));
            session.finishTransaction(false);
            assertEquals("205", scalar(session, "SELECT count(*) FROM " + table.qualified()));
        }
    }

    @Test public void requestsAnEnginePlanOnAReadOnlyConnectionWithBoundValues() throws Exception {
        try (var session = new JdbcSession(fixture())) {
            session.connect();
            var object = session.schema().getFirst();
            var plan = SqlText.explain(object.selectSql() + " WHERE id=:id", SqlText.Dialect.SQLITE);
            var bindings = java.util.Map.of("id", SqlValue.of(SqlValue.Type.INTEGER, "3", false));
            var result = (QueryPage) session.execute(plan, bindings, new QueryRequest());
            assertTrue(result.columns().stream().anyMatch(column -> column.label().equalsIgnoreCase("detail")));
            assertFalse(result.rows().isEmpty());
        }
    }

    @Test public void filtersAndPagesATableWithoutIssuingAnEditableSnapshot() throws Exception {
        var source = fixture();
        var writable = new SqliteSource(source.name(), source.database(), source.driver(), true);
        try (var session = new JdbcSession(writable)) {
            session.connect();
            var table = session.schema().getFirst();
            var filtered = session.openTable(new TableQuery(table, "id > 2 AND ';' = ';'", "id DESC"), new QueryRequest());
            assertTrue(filtered.data().hasNext());
            assertEquals("205", filtered.data().rows().getFirst().cells().getFirst().value());
            assertFalse(filtered.protection().isEmpty());
            var last = session.next(new QueryRequest());
            assertEquals(3, last.rows().size());
            assertEquals("3", last.rows().getLast().cells().getFirst().value());
            assertThrows(DatabaseProblem.class,
                    () -> session.applyTableChanges(filtered, List.of(), new QueryRequest()));

            for (String boundary : List.of("id > 2; SELECT 1", "id > 2 -- comment", "(id > 2", "id > :bound")) {
                assertThrows(boundary, IllegalArgumentException.class, () -> new TableQuery(table, boundary, ""));
            }
            assertThrows(IllegalArgumentException.class, () -> new TableQuery(table, "", "id LIMIT 2"));
            var initial = session.openTable(new TableQuery(table, "", ""), new QueryRequest());
            assertFalse(initial.data().hasNext());
            assertEquals("1", initial.data().rows().getFirst().cells().getFirst().value());
            assertTrue(initial.protection().isEmpty());
        }
    }

    @Test public void describesActualSchemaColumnsAndStoredDdl() throws Exception {
        var source = fixture();
        var writable = new SqliteSource(source.name(), source.database(), source.driver(), true);
        try (var session = new JdbcSession(writable)) {
            session.connect();
            run(session, """
                    CREATE TABLE "keyed ""table" (
                      part_b INTEGER NOT NULL,
                      part_a TEXT NOT NULL,
                      payload TEXT,
                      label TEXT GENERATED ALWAYS AS (part_a || payload) STORED,
                      PRIMARY KEY (part_a, part_b)
                    )
                    """);
            var table = session.schema().stream().filter(item -> item.name().equals("keyed \"table")).findFirst().orElseThrow();
            var definition = session.describe(table);
            assertTrue(definition.ddl().contains("PRIMARY KEY (part_a, part_b)"));
            assertFalse(definition.clipped());
            assertEquals(List.of(
                    new TableDefinition.Column("part_b", "INTEGER", true, 2, 0),
                    new TableDefinition.Column("part_a", "TEXT", true, 1, 0),
                    new TableDefinition.Column("payload", "TEXT", false, 0, 0),
                    new TableDefinition.Column("label", "TEXT", false, 0, 3)), definition.columns());
            var view = session.describe(new JdbcSession.SchemaObject("sample_view", "view"));
            assertTrue(view.ddl().startsWith("CREATE VIEW sample_view"));
            assertEquals("id", view.columns().getFirst().name());
            run(session, "DROP TABLE \"keyed \"\"table\"");
            assertThrows(DatabaseProblem.class, () -> session.describe(table));
        }
    }

    @Test public void appliesExactCompositeKeyEditsAndDeleteAsOnePendingBatch() throws Exception {
        var source = fixture();
        var writable = new SqliteSource(source.name(), source.database(), source.driver(), true);
        try (var session = new JdbcSession(writable)) {
            session.connect();
            run(session, """
                    CREATE TABLE records (
                        part_a INTEGER NOT NULL,
                        part_b TEXT COLLATE NOCASE NOT NULL,
                        payload TEXT CHECK (payload <> 'rejected'),
                        bytes BLOB,
                        generated TEXT GENERATED ALWAYS AS (part_b || payload) STORED,
                        PRIMARY KEY (part_a, part_b)
                    )
                    """);
            run(session, "INSERT INTO records VALUES (1, 'a', 'First', X'abcdef'), (1, 'b', 'Second', X'00')");
            session.finishTransaction(true);
            var object = new JdbcSession.SchemaObject("records", "table");
            var table = session.openTable(object, new QueryRequest());
            assertEquals("", table.protection());
            assertEquals("", table.rowProtection(0));
            assertNull(table.columnType(0));
            assertNull(table.columnType(4));
            assertEquals(SqlValue.Type.BINARY, table.columnType(3));
            assertEquals("ABCDEF", table.data().rows().getFirst().cells().get(3).display());

            var good = change(0, 2, "changed");
            var bad = change(1, 2, "rejected");
            assertThrows(DatabaseProblem.class, () -> session.applyTableChanges(table, List.of(good, bad), new QueryRequest()));
            assertEquals("First", scalar(session, "SELECT payload FROM records WHERE part_b='a'"));
            assertThrows(DatabaseProblem.class, () -> session.applyTableChanges(table, List.of(good), new QueryRequest()));

            var fresh = session.openTable(object, new QueryRequest());
            var deletion = new TableSnapshot.Change(1, true, java.util.Map.of());
            assertEquals(2, session.applyTableChanges(fresh, List.of(good, deletion), new QueryRequest()));
            assertEquals("1", scalar(session, "SELECT count(*) FROM records"));
            try (var inspector = new JdbcSession(source)) {
                inspector.connect();
                assertEquals("2", scalar(inspector, "SELECT count(*) FROM records"));
            }
            session.finishTransaction(true);
            assertEquals("changed", scalar(session, "SELECT payload FROM records WHERE part_b='a'"));
            assertEquals("1", scalar(session, "SELECT count(*) FROM records"));
        }
    }

    @Test public void protectsSnapshotsWithoutKeysAndRowsWithoutExactOriginalValues() throws Exception {
        var source = fixture();
        var writable = new SqliteSource(source.name(), source.database(), source.driver(), true);
        try (var session = new JdbcSession(writable)) {
            session.connect();
            run(session, "CREATE TABLE unkeyed (payload TEXT)");
            run(session, "INSERT INTO unkeyed VALUES ('sample')");
            var unkeyed = session.openTable(new JdbcSession.SchemaObject("unkeyed", "table"), new QueryRequest());
            assertFalse(unkeyed.protection().isEmpty());

            run(session, "CREATE TABLE protected (key TEXT PRIMARY KEY, payload TEXT, numeric_value REAL)");
            run(session, "INSERT INTO protected VALUES (NULL, 'null key', NULL), ('long', hex(zeroblob(9000)), NULL), "
                    + "('nul-text', 'A'||char(0)||'B', NULL), ('real', 'fraction', 1.25)");
            var table = session.openTable(new JdbcSession.SchemaObject("protected", "table"), new QueryRequest());
            assertEquals(4, table.data().rows().size());
            for (int row = 0; row < 4; row++) assertFalse(table.rowProtection(row).isEmpty());
            var deletion = new TableSnapshot.Change(0, true, java.util.Map.of());
            assertThrows(IllegalArgumentException.class, () -> session.applyTableChanges(table, List.of(deletion), new QueryRequest()));
            assertEquals("4", scalar(session, "SELECT count(*) FROM protected"));
        }
    }

    @Test public void boundedBrowseDoesNotReplaceEditableOriginalsOrCrossSessions() throws Exception {
        var source = fixture();
        var writable = new SqliteSource(source.name(), source.database(), source.driver(), true);
        var limits = new ResultLimits(2, 5, 8192, 128, 8, 16);
        try (var writer = new JdbcSession(writable, limits); var other = new JdbcSession(source, limits)) {
            writer.connect();
            other.connect();
            run(writer, "CREATE TABLE paged_edits (id INTEGER PRIMARY KEY, note TEXT)");
            run(writer, "INSERT INTO paged_edits SELECT id, 'item' FROM " + writer.schema().stream()
                    .filter(item -> item.name().startsWith("measure")).findFirst().orElseThrow().qualified());
            writer.finishTransaction(true);
            var table = new JdbcSession.SchemaObject("paged_edits", "table");
            var snapshot = writer.openTable(table, new QueryRequest());
            var draft = change(0, 1, "reviewed");
            assertThrows(DatabaseProblem.class, () -> other.browseSnapshot(snapshot, new QueryRequest()));
            var first = writer.browseSnapshot(snapshot, new QueryRequest());
            assertEquals(2, first.rows().size());
            assertTrue(first.hasNext());
            assertEquals("3", writer.next(new QueryRequest()).rows().getFirst().cells().getFirst().value());
            var last = writer.next(new QueryRequest());
            assertFalse(last.hasNext());
            assertEquals(5, last.totalRows());
            assertTrue(last.notice().contains("5 rows"));
            assertEquals("1", snapshot.data().rows().getFirst().cells().getFirst().value());
            assertFalse(snapshot.retired());
            var cancelled = new QueryRequest();
            cancelled.stop();
            assertThrows(DatabaseProblem.class, () -> writer.browseSnapshot(snapshot, cancelled));
            assertTrue(writer.browseSnapshot(snapshot, new QueryRequest()).hasNext());
            assertTrue(writer.stopPaging());
            assertEquals(1, writer.applyTableChanges(snapshot, List.of(draft), new QueryRequest()));
            assertTrue(snapshot.retired());
            assertEquals("item", scalar(other, "SELECT note FROM paged_edits WHERE id=1"));
            writer.finishTransaction(true);
            assertEquals("reviewed", scalar(other, "SELECT note FROM paged_edits WHERE id=1"));

            var stale = writer.openTable(table, new QueryRequest());
            writer.finishTransaction(false);
            assertTrue(stale.retired());
            assertThrows(DatabaseProblem.class, () -> writer.browseSnapshot(stale, new QueryRequest()));
            var previous = writer.openTable(table, new QueryRequest());
            run(writer, "ALTER TABLE paged_edits ADD COLUMN extra TEXT");
            assertTrue(previous.retired());
            assertThrows(DatabaseProblem.class, () -> writer.applyTableChanges(previous, List.of(draft), new QueryRequest()));
            writer.finishTransaction(false);
            var replaced = writer.openTable(table, new QueryRequest());
            writer.openTable(table, new QueryRequest());
            assertThrows(DatabaseProblem.class, () -> writer.browseSnapshot(replaced, new QueryRequest()));
        }
    }

    private static TableSnapshot.Change change(int row, int column, String value) {
        return new TableSnapshot.Change(row, false, java.util.Map.of(column, SqlValue.of(SqlValue.Type.TEXT, value, false)));
    }

    @Test public void doesNotCreateMissingFilesForWritableProfiles() throws Exception {
        var source = fixture();
        Path absent = source.database().resolveSibling("absent.db");
        try (var session = new JdbcSession(new SqliteSource("Owned", absent, source.driver(), true))) {
            assertThrows(DatabaseProblem.class, session::connect);
        }
        assertFalse(Files.exists(absent));
    }

    private static String committedRows(SqliteSource source) {
        try (var inspector = new JdbcSession(source)) {
            inspector.connect();
            assertThrows(DatabaseProblem.class, () -> inspector.finishTransaction(true));
            return scalar(inspector, "SELECT count(*) FROM \"measure \"\"sample\"");
        }
    }

    private static String scalar(JdbcSession session, String statement) {
        return ((QueryPage) run(session, statement)).rows().getFirst().cells().getFirst().value();
    }

    private static SqlResult run(JdbcSession session, String statement) {
        return session.execute(SqlText.compile(statement), java.util.Map.of(), new QueryRequest());
    }

    private static QueryPage query(JdbcSession session, String statement, QueryRequest request) {
        return (QueryPage) session.execute(SqlText.compile(statement), java.util.Map.of(), request);
    }

    private static boolean inDriver(Thread thread) {
        return Arrays.stream(thread.getStackTrace()).anyMatch(frame -> frame.getClassName().equals("org.sqlite.core.NativeDB")
                && frame.getMethodName().equals("step"));
    }

    private SqliteSource fixture() throws Exception {
        Path root = folder.newFolder("local file # fixture").toPath();
        Path jar = Files.copy(Path.of(System.getProperty("karyoforge.database.sqlite.driver")), root.resolve("selected.jar"));
        Path create = root.resolve("samples.db");
        try (var lease = DriverLease.open(jar, "org.sqlite.JDBC");
             var connection = lease.driver().connect("jdbc:sqlite:" + create, new Properties());
             var statement = connection.createStatement()) {
            assertNotNull(connection);
            statement.execute("CREATE TABLE \"measure \"\"sample\" (id INTEGER PRIMARY KEY, exact, label)");
            statement.execute("INSERT INTO \"measure \"\"sample\" VALUES (1, 9223372036854775807, ''), (2, 'text', NULL)");
            statement.execute("WITH RECURSIVE n(i) AS (SELECT 3 UNION ALL SELECT i+1 FROM n WHERE i<205) " +
                    "INSERT INTO \"measure \"\"sample\" SELECT i,i,'sample' FROM n");
            statement.execute("CREATE VIEW sample_view AS SELECT id FROM \"measure \"\"sample\"");
        } catch (SQLException failure) {
            throw new AssertionError("Could not prepare the owned SQLite fixture", failure);
        }
        return new SqliteSource("Owned SQLite", create, jar);
    }
}
