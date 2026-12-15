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

    private long svgPixels;

    record Preview(String body, java.awt.Image image, String format, boolean reduced, long svgPixels) {
        void discard() { if (image != null) image.flush(); }
    }

    record Plot(String svg, String raster, String format) {
        private Preview prepare(long available) throws Exception {
            NotebookStaticSvg.Preview vector = null;
            if (svg != null && available > 0) {
                try {
                    vector = NotebookStaticSvg.prepare(svg, available);
                } catch (Exception | LinkageError unsupported) {
                    if (raster == null) return null;
                }
            }
            if (raster != null && (vector == null || vector.reduced()) && !Thread.currentThread().isInterrupted()) {
                try {
                    var image = NotebookOutputImage.prepare(raster, format);
                    if (vector != null) vector.image().flush();
                    return new Preview("", image, format.toUpperCase(java.util.Locale.ROOT), false, 0);
                } catch (Exception invalid) {
                    if (vector == null) return null;
                }
            }
            return vector == null ? null : new Preview("", vector.image(), "SVG", vector.reduced(), vector.pixels());
        }
    }

    private record Job(Group group, String source, Plot plot, Consumer<Preview> publish) {}

    /** One cell generation. Replacing live output retires its pending and published views together. */
    final class Group {
        private final Runnable resize;
        private int reservedSlots;
        private int reservedSource;
        private int reservedHtml;
        private long reservedPixels;
        private final java.util.List<java.awt.Image> images = new java.util.ArrayList<>();
        private boolean released;

        Group(Runnable resize) { this.resize = resize; }

        boolean enqueue(String source, Consumer<Preview> publish) {
            if (source.isBlank() || source.length() > NotebookStaticHtml.MAX_INPUT) return false;
            return submit(source, null, publish);
        }

        boolean enqueue(Plot plot, Consumer<Preview> publish) {
            if (plot.svg != null && plot.svg.length() > 2_000_000 - sourceChars) {
                plot = new Plot(null, plot.raster, plot.format);
            }
            if (plot.raster == null && plot.svg == null) return false;
            // Raster data has its own four-image page limit and per-image encoded byte limit.
            return submit(plot.svg == null ? "" : plot.svg, plot, publish);
        }

        private boolean submit(String source, Plot plot, Consumer<Preview> publish) {
            if (released || slots >= 50 || source.length() > 2_000_000 - sourceChars) return false;
            slots++;
            reservedSlots++;
            sourceChars += source.length();
            reservedSource += source.length();
            waiting.addLast(new Job(this, source, plot, publish));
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
            svgPixels -= reservedPixels;
            images.forEach(java.awt.Image::flush);
            images.clear();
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
        long remainingPixels = 2_000_000 - svgPixels;
        task = new FutureTask<>(() -> {
            var result = prepare(job, available, remainingPixels);
            SwingUtilities.invokeLater(() -> deliver(job, result));
            return null;
        });
        try {
            WORKER.execute(task);
        } catch (RejectedExecutionException full) {
            SwingUtilities.invokeLater(() -> deliver(job, null));
        }
    }

    private static Preview prepare(Job job, int available, long remainingPixels) {
        try {
            if (job.plot != null) return job.plot.prepare(remainingPixels);
            if (available == 0 || Thread.currentThread().isInterrupted()) return null;
            var parsed = NotebookStaticHtml.prepare(job.source);
            if (parsed.body().isBlank() || parsed.body().length() > available) return null;
            return new Preview(parsed.body(), null, "HTML", parsed.reduced(), 0);
        } catch (Exception | LinkageError | StackOverflowError unsupported) {
            return null;
        }
    }

    private void deliver(Job job, Preview result) {
        if (running != job || job.group.released) {
            if (result != null) result.discard();
            return;
        }
        try {
            if (result != null) {
                if (result.image != null) job.group.images.add(result.image);
                svgPixels += result.svgPixels;
                job.group.reservedPixels += result.svgPixels;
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
