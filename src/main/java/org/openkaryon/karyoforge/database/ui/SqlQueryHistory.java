package org.openkaryon.karyoforge.database.ui;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** In-memory attempts for one result tab. No parameters, driver messages or row data. */
final class SqlQueryHistory {
    static final int MAX_ENTRIES = 20;
    static final int MAX_BYTES = 1_048_576;
    enum Outcome { RUNNING, SUCCEEDED, FAILED }

    record Entry(long id, Instant started, String sql, boolean explain, Outcome outcome, long millis, int bytes) {
        @Override public String toString() {
            return "#" + id + (explain ? " Explain" : " Run") + " · " + outcome + " · " + millis + " ms";
        }
    }

    private final ArrayDeque<Entry> entries = new ArrayDeque<>();
    private long sequence;
    private int bytes;

    synchronized long begin(String sql, boolean explain) {
        if (sql.length() > MAX_BYTES) return -1;
        int length = sql.getBytes(StandardCharsets.UTF_8).length;
        if (length > MAX_BYTES) return -1;
        var entry = new Entry(++sequence, Instant.now(), sql, explain, Outcome.RUNNING, 0, length);
        entries.addFirst(entry);
        bytes += length;
        while (bytes > MAX_BYTES || entries.size() > MAX_ENTRIES) bytes -= entries.removeLast().bytes();
        return entry.id();
    }

    synchronized void finish(long id, boolean success, long elapsedNanos) {
        // This tab runs one command at a time. Never resurrect a cleared or superseded attempt.
        var latest = entries.peekFirst();
        if (latest == null || latest.id() != id || latest.outcome() != Outcome.RUNNING) return;
        entries.removeFirst();
        entries.addFirst(new Entry(id, latest.started(), latest.sql(), latest.explain(),
                success ? Outcome.SUCCEEDED : Outcome.FAILED,
                Math.max(0, TimeUnit.NANOSECONDS.toMillis(elapsedNanos)), latest.bytes()));
    }

    synchronized List<Entry> entries() { return List.copyOf(entries); }

    synchronized void clear() {
        entries.clear();
        bytes = 0;
    }
}
