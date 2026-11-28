package org.openkaryon.karyoforge.biology.genome;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.DocumentsEditor;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorState;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.UserDataHolderBase;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.WrapLayout;
import org.jetbrains.annotations.NotNull;
import org.openkaryon.karyoforge.data.preview.EditorFileContext;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.beans.PropertyChangeListener;
import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;

/** Explicit native locus queries preserve the last completed track on cancellation or failure. */
public final class GenomeEditor extends UserDataHolderBase implements DocumentsEditor {
    @FunctionalInterface interface Query { GenomeResult read(Path path, GenomeRegion region, Runnable cancellation) throws IOException; }
    private final Project project;
    private final VirtualFile file;
    private final Query query;
    private final JPanel panel = new JPanel(new BorderLayout());
    private final JComponent component;
    private final JTextField locus = new JTextField("chr1:1-1000", 24);
    private final JTextArea details = text("Genome record details");
    private final JTextArea status = text("Genome query status");
    private final GenomeTrackView tracks = new GenomeTrackView(this::selected);
    private final JButton stop = button("Stop query", this::stop);
    private final JButton zoomIn = button("Zoom in", () -> zoom(.5));
    private final JButton zoomOut = button("Zoom out", () -> zoom(2));
    private Read active;
    private boolean disposed;

    public GenomeEditor(Project project, VirtualFile file) { this(project, file, GenomeProcess::query); }
    GenomeEditor(Project project, VirtualFile file, Query query) {
        this.project = project; this.file = file; this.query = query;
        component = EditorFileContext.wrap(panel, project, file, this);
        locus.getAccessibleContext().setAccessibleName("Genome locus");
        locus.addActionListener(event -> queryLocus(locus.getText()));
        var controls = new JPanel(new WrapLayout(FlowLayout.LEADING, 4, 2));
        controls.add(locus); controls.add(button("Query locus", () -> queryLocus(locus.getText())));
        controls.add(stop); controls.add(zoomIn); controls.add(zoomOut);
        panel.add(controls, BorderLayout.NORTH);
        var split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JBScrollPane(tracks), new JBScrollPane(details));
        split.setResizeWeight(.75); panel.add(split, BorderLayout.CENTER);
        status.setRows(3); panel.add(status, BorderLayout.SOUTH);
        String required = switch (GenomeSourceKind.detect(file.getName())) {
            case FASTA -> "An existing .fai index is required; BGZF sources also need .gzi.";
            case BAM -> "An existing .bai or .csi BAM index is required.";
            default -> "An existing .tbi or text .csi index is required.";
        };
        report("Enter contig:start-end (1-based inclusive, up to 1,000,000 bases), then Query locus. " + required);
    }

    public CompletableFuture<GenomeResult> queryLocus(String expression) {
        if (!ApplicationManager.getApplication().isDispatchThread()) throw new IllegalStateException("Request a locus on the UI thread.");
        if (!isValid() || project.isDisposed()) return CompletableFuture.failedFuture(new CancellationException("Genome editor closed."));
        GenomeRegion region;
        try { region = GenomeRegion.parse(expression); }
        catch (IllegalArgumentException invalid) { report(invalid.getMessage()); return CompletableFuture.failedFuture(invalid); }
        if (unsaved()) {
            var failure = new IOException("Save the Text editor before querying an existing index.");
            report(failure.getMessage()); return CompletableFuture.failedFuture(failure);
        }
        stop(false);
        var operation = new Read(region, file.getModificationStamp());
        active = operation; locus.setText(region.toString());
        report("Querying existing genomic index for " + region + "…");
        Path path = file.toNioPath();
        new Task.Backgroundable(project, "Query indexed genomic locus", true) {
            private GenomeResult result;
            private IOException failure;
            @Override public void run(@NotNull ProgressIndicator indicator) {
                operation.indicator = indicator;
                try {
                    result = query.read(path, region, () -> {
                        if (operation.cancelled || project.isDisposed()) throw new ProcessCanceledException();
                        indicator.checkCanceled();
                    });
                } catch (IOException error) { failure = error; }
            }
            @Override public void onSuccess() {
                if (!finish(operation)) return;
                if (unsaved() || operation.fileStamp != file.getModificationStamp()) {
                    fail(operation, new IOException("The source changed. Save Text and prepare a consistent index before querying again.")); return;
                }
                if (failure != null) { fail(operation, failure); return; }
                if (result == null || !result.region().equals(operation.region)) {
                    fail(operation, new IOException("The local decoder returned no result for this locus.")); return;
                }
                tracks.showResult(result);
                if (result.items().isEmpty()) details.setText("No overlapping indexed records.");
                report(result.region() + " · " + result.items().size() + (result.items().size() == 1 ? " record · " : " records · ") + result.access()
                        + "\nData bytes read: " + result.dataBytes() + "; index bytes read: " + result.indexBytes()
                        + (result.limited() ? " · Record limit reached." : "") + "\n" + String.join("\n", result.notes()));
                operation.future.complete(result);
            }
            @Override public void onCancel() {
                if (finish(operation)) { operation.future.completeExceptionally(new CancellationException("Query stopped.")); report("Query stopped. The last completed track remains available."); }
            }
            @Override public void onThrowable(@NotNull Throwable error) {
                if (finish(operation)) fail(operation, error);
            }
        }.queue();
        return operation.future;
    }
    private boolean unsaved() {
        var documents = FileDocumentManager.getInstance();
        var document = documents.getCachedDocument(file);
        return document != null && documents.isDocumentUnsaved(document);
    }
    private boolean finish(Read operation) {
        if (active == operation) active = null;
        else { operation.future.completeExceptionally(new CancellationException("Query replaced.")); return false; }
        if (!isValid() || project.isDisposed()) { operation.future.completeExceptionally(new CancellationException("Genome editor closed.")); return false; }
        updateControls(); return true;
    }
    private void fail(Read operation, Throwable error) {
        String message = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
        int end = Math.min(4096, message.length());
        if (end < message.length() && end > 0 && Character.isHighSurrogate(message.charAt(end - 1))) end--;
        report("Cannot query locus: " + message.substring(0, end));
        operation.future.completeExceptionally(error);
    }
    public void stop() { stop(true); }
    private void stop(boolean report) {
        var operation = active; active = null;
        if (operation == null) return;
        operation.cancelled = true;
        if (operation.indicator != null) operation.indicator.cancel();
        operation.future.completeExceptionally(new CancellationException("Query stopped or replaced."));
        if (report && !disposed) report("Query stopped. The last completed track remains available.");
    }
    private void zoom(double factor) {
        try { queryLocus(GenomeRegion.parse(locus.getText()).zoom(factor).toString()); }
        catch (IllegalArgumentException invalid) { report(invalid.getMessage()); }
    }
    private void selected(GenomeResult.Item item) {
        var shown = tracks.snapshot();
        if (shown == null) return;
        details.setText(item.kind() + ": " + item.name() + "\n" + shown.region().contig() + ":" + item.start() + "-" + item.end()
                + "\nStrand: " + (item.reverse() ? "reverse" : "forward") + "\n" + item.detail());
        details.setCaretPosition(0);
    }
    private void report(String value) { status.setText(value); status.setCaretPosition(0); updateControls(); }
    private void updateControls() {
        stop.setEnabled(active != null);
        boolean zoom = active == null && tracks.snapshot() != null;
        zoomIn.setEnabled(zoom); zoomOut.setEnabled(zoom);
    }
    private static JButton button(String title, Runnable action) { var button = new JButton(title); button.addActionListener(event -> action.run()); return button; }
    private static JTextArea text(String name) {
        var area = new JTextArea(); area.setEditable(false); area.setLineWrap(true); area.getAccessibleContext().setAccessibleName(name); return area;
    }
    public GenomeTrackView tracks() { return tracks; }
    public boolean isQuerying() { return active != null; }
    public String statusText() { return status.getText(); }
    @Override public @NotNull JComponent getComponent() { return component; }
    @Override public @NotNull JComponent getPreferredFocusedComponent() { return locus; }
    @Override public @NotNull String getName() { return "Genome"; }
    @Override public VirtualFile getFile() { return file; }
    @Override public void setState(@NotNull FileEditorState state) {}
    @Override public boolean isModified() { return false; }
    @Override public boolean isValid() { return !disposed && file.isValid(); }
    @Override public Document @NotNull [] getDocuments() { return Document.EMPTY_ARRAY; }
    @Override public void addPropertyChangeListener(@NotNull PropertyChangeListener listener) {}
    @Override public void removePropertyChangeListener(@NotNull PropertyChangeListener listener) {}
    @Override public void dispose() { disposed = true; stop(false); tracks.showResult(null); details.setText(""); panel.removeAll(); }
    private static final class Read {
        final GenomeRegion region; final long fileStamp;
        final CompletableFuture<GenomeResult> future = new CompletableFuture<>();
        volatile boolean cancelled; volatile ProgressIndicator indicator;
        Read(GenomeRegion region, long fileStamp) { this.region = region; this.fileStamp = fileStamp; }
    }
}
