package org.openkaryon.karyoforge.database.ui;

import org.junit.Test;
import org.openkaryon.karyoforge.database.core.QueryPage.Cell;
import org.openkaryon.karyoforge.database.core.QueryPage.Column;
import org.openkaryon.karyoforge.database.core.QueryPage.Row;

import javax.swing.JTable;
import javax.swing.SwingUtilities;
import java.util.List;

import static org.junit.Assert.*;

public final class SqlQueryHistoryTest {
    @Test public void retainsOnlyTheNewestAttemptsWithoutLoggingSql() {
        var history = new SqlQueryHistory();
        for (int i = 0; i < 25; i++) {
            long id = history.begin("SELECT " + i, true);
            history.finish(id, true, 12_000_000);
        }
        var entries = history.entries();
        assertEquals(20, entries.size());
        assertEquals("SELECT 24", entries.getFirst().sql());
        assertEquals("SELECT 5", entries.getLast().sql());
        assertEquals(12L, entries.getFirst().millis());
        assertTrue(entries.getFirst().explain());
        assertFalse(entries.toString().contains("SELECT"));
    }

    @Test public void utf8BudgetEvictsOldTextAndSkipsOversizedStatements() {
        var history = new SqlQueryHistory();
        for (int i = 0; i < 8; i++) history.begin("Ω".repeat(100_000), false);
        var before = history.entries();
        assertEquals(5, before.size());
        assertEquals(1_000_000, before.stream().mapToInt(SqlQueryHistory.Entry::bytes).sum());
        assertEquals(-1L, history.begin("Ω".repeat(600_000), false));
        history.finish(-1, false, 1);
        assertEquals(before, history.entries());
    }

    @Test public void clearAndLateCompletionCannotReplaceOrResurrectAnAttempt() {
        var history = new SqlQueryHistory();
        long first = history.begin("SELECT 1", false);
        history.clear();
        long second = history.begin("SELECT :sample", false);
        history.finish(first, false, 1);
        assertEquals(SqlQueryHistory.Outcome.RUNNING, history.entries().getFirst().outcome());
        history.finish(second, false, 2);
        history.finish(second, true, 3);
        assertEquals(SqlQueryHistory.Outcome.FAILED, history.entries().getFirst().outcome());
        assertEquals("SELECT :sample", history.entries().getFirst().sql());
        history.clear();
        history.finish(second, true, 4);
        assertTrue(history.entries().isEmpty());
    }

    @Test public void selectionFollowsVisibleOrderAndRetainsNullAndClippingMetadata() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var model = new FetchedGridModel(List.of(new Column("key", "TEXT"), new Column("value", "BLOB")),
                    List.of(new Row(List.of(new Cell(Cell.Kind.TEXT, "b", false), new Cell(Cell.Kind.NULL, null, false))),
                            new Row(List.of(new Cell(Cell.Kind.TEXT, "a", false), new Cell(Cell.Kind.BINARY, "0x11", true)))));
            var table = new JTable(model);
            assertNull(FetchedGridModel.selected(table));
            table.setAutoCreateRowSorter(true);
            table.getRowSorter().toggleSortOrder(0);
            table.moveColumn(1, 0);
            table.changeSelection(0, 0, false, false);
            var clipped = FetchedGridModel.selected(table);
            assertEquals("0x11", clipped.text());
            assertTrue(clipped.description().contains("truncated"));
            assertFalse(clipped.toString().contains("0x11"));
            table.changeSelection(1, 0, false, false);
            var empty = FetchedGridModel.selected(table);
            assertEquals("SQL NULL", empty.text());
            assertEquals(Cell.Kind.NULL, empty.cell().kind());
        });
    }
}
