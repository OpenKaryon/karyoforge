package org.openkaryon.karyoforge.notebook.editor;

import javax.swing.SwingUtilities;
import java.util.ArrayDeque;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** One running preparation per visible page. All state except preparation itself belongs to the EDT. */
final class NotebookPreviewQueue {
    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16), Thread.ofPlatform().daemon().name("KaryoForge notebook preview").factory());
    static { WORKER.allowCoreThreadTimeOut(true); }

    private final ArrayDeque<Job> waiting = new ArrayDeque<>();
    private Job running;
    private FutureTask<Void> task;
    private int slots;
    private int sourceChars;
    private int htmlChars;

    record Preview(String body, boolean reduced) {}

    private record Job(Group group, String source, Consumer<Preview> publish) {}

    /** One cell generation. Replacing live output retires its pending and published views together. */
    final class Group {
        private final Runnable resize;
        private int reservedSlots;
        private int reservedSource;
        private int reservedHtml;
        private boolean released;

        Group(Runnable resize) { this.resize = resize; }

        boolean enqueue(String source, Consumer<Preview> publish) {
            if (released || slots >= 50 || source.isBlank() || source.length() > NotebookStaticHtml.MAX_INPUT
                    || source.length() > 2_000_000 - sourceChars) return false;
            slots++;
            reservedSlots++;
            sourceChars += source.length();
            reservedSource += source.length();
            waiting.addLast(new Job(this, source, publish));
            schedule();
            return true;
        }

        void resize() { if (!released) resize.run(); }

        void release() {
            if (released) return;
            released = true;
            waiting.removeIf(job -> job.group == this);
            slots -= reservedSlots;
            sourceChars -= reservedSource;
            htmlChars -= reservedHtml;
            if (running != null && running.group == this) {
                task.cancel(true);
                WORKER.remove(task);
                running = null;
                task = null;
                schedule();
            }
        }
    }

    boolean pending() { return running != null || !waiting.isEmpty(); }

    private void schedule() {
        if (running != null || waiting.isEmpty()) return;
        var job = waiting.removeFirst();
        running = job;
        int available = 200_000 - htmlChars;
        task = new FutureTask<>(() -> {
            var result = prepare(job.source, available);
            SwingUtilities.invokeLater(() -> deliver(job, result));
            return null;
        });
        try {
            WORKER.execute(task);
        } catch (RejectedExecutionException full) {
            SwingUtilities.invokeLater(() -> deliver(job, null));
        }
    }

    private static Preview prepare(String source, int available) {
        try {
            if (available == 0 || Thread.currentThread().isInterrupted()) return null;
            var parsed = NotebookStaticHtml.prepare(source);
            if (parsed.body().isBlank() || parsed.body().length() > available) return null;
            return new Preview(parsed.body(), parsed.reduced());
        } catch (RuntimeException | LinkageError unsupported) {
            return null;
        }
    }

    private void deliver(Job job, Preview result) {
        if (running != job || job.group.released) return;
        try {
            if (result != null) {
                htmlChars += result.body.length();
                job.group.reservedHtml += result.body.length();
            }
            job.publish.accept(result);
            job.group.resize();
        } finally {
            if (running == job) {
                running = null;
                task = null;
                schedule();
            }
        }
    }
}
