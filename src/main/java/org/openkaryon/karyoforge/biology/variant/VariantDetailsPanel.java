package org.openkaryon.karyoforge.biology.variant;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.components.JBScrollPane;
import org.jetbrains.annotations.NotNull;
import javax.swing.*;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.util.ArrayDeque;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;

/** Independently cancellable details cannot replace a different source, selected row or field page. */
final class VariantDetailsPanel extends JPanel implements AutoCloseable {
    private final Project project;private final VirtualFile file;private final Runnable changed;
    private final JTextArea text = new JTextArea(), status = new JTextArea();
    private final JButton previous = new JButton("Previous fields"), next = new JButton("Next fields");
    private VariantEditorBackend owner;private int row = -1;private VariantDetails.Page page;
    private ArrayDeque<Integer> history = new ArrayDeque<>();private Request active;
    private CompletableFuture<Void> completion = CompletableFuture.completedFuture(null);private volatile boolean closed;
    VariantDetailsPanel(Project project, VirtualFile file, Runnable changed) {
        super(new BorderLayout());this.project = project;this.file = file;this.changed = changed;
        text.setEditable(false);text.setLineWrap(false);text.getAccessibleContext().setAccessibleName("Variant details");
        status.setEditable(false);status.setLineWrap(true);status.getAccessibleContext().setAccessibleName("Variant detail status");
        var toolbar = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 0));toolbar.add(previous);toolbar.add(next);add(toolbar, BorderLayout.NORTH);add(new JBScrollPane(text), BorderLayout.CENTER);add(status, BorderLayout.SOUTH);
        previous.addActionListener(event -> previous());next.addActionListener(event -> next());status.setText("Select a source record to read all populated fields.");refreshButtons();
    }
    void select(VariantEditorBackend backend, int sourceRow) {
        ui();if (backend == null || sourceRow < 0) {clear();return;}if (owner == backend && row == sourceRow && (active != null || page != null)) return;
        clear();owner = backend;row = sourceRow;load(0, new ArrayDeque<>());
    }
    CompletableFuture<Void> next() {ui();if (active != null || page == null || page.nextColumn() == page.schemaColumns()) return CompletableFuture.failedFuture(new IllegalStateException("No next detail fields."));var planned = new ArrayDeque<>(history);planned.addLast(page.query().firstColumn());return load(page.nextColumn(), planned);}
    CompletableFuture<Void> previous() {ui();if (active != null || history.isEmpty()) return CompletableFuture.failedFuture(new IllegalStateException("No previous detail fields."));var planned = new ArrayDeque<>(history);int cursor = planned.removeLast();return load(cursor, planned);}
    private CompletableFuture<Void> load(int cursor, ArrayDeque<Integer> planned) {
        if (!validSource() || unsaved()) {clear();status.setText("Save Text and Reload before reading variant details.");return completion = CompletableFuture.failedFuture(new CancellationException("Variant detail source changed or closed."));}
        stop();var request = new Request(owner, new VariantDetails.Query(row, cursor), file.getModificationStamp());active = request;completion = request.future;
        status.setText("Reading all populated fields for source record " + (row + 1) + "…");controls();
        new Task.Backgroundable(project, "Read variant details", true) {
            @Override public void run(@NotNull ProgressIndicator indicator) {
                request.indicator = indicator;Runnable check = () -> {if (request.cancelled || closed || project.isDisposed()) throw new ProcessCanceledException();indicator.checkCanceled();};
                try {request.result = request.owner.details(request.query, check);check.run();if (!request.result.query().equals(request.query) || request.result.sourceRows() != request.owner.summary().rows() || request.result.schemaColumns() != request.owner.summary().columns().size()) throw new IllegalStateException("Variant detail reply differs from its source row or schema.");}catch (Exception failure) {request.failure = failure;}
            }
            private void done() {
                boolean current = active == request && owner == request.owner && row == request.query.row();if (active == request) active = null;
                boolean sourceChanged = !validSource() || unsaved() || file.getModificationStamp() != request.stamp;
                if (!current || sourceChanged || request.cancelled || request.failure != null || request.result == null) {
                    Throwable failure = request.failure != null ? request.failure : new CancellationException("Variant detail request stopped, replaced or changed.");
                    if (current && !closed && !project.isDisposed()) {if (sourceChanged) {page = null;history.clear();text.setText("");}status.setText(sourceChanged ? "The source changed. Save Text and Reload before reading details." : "Detail reading failed or stopped: " + message(failure));}
                    request.future.completeExceptionally(failure);
                }else {page = request.result;history = planned;render(page);request.future.complete(null);}
                if (!closed && !project.isDisposed()) controls();
            }
            @Override public void onSuccess() {done();}
            @Override public void onCancel() {request.cancelled = true;done();}
            @Override public void onThrowable(@NotNull Throwable failure) {request.failure = failure;done();}
        }.queue();return completion;
    }
    private void render(VariantDetails.Page page) {
        var body = new StringBuilder();if (page.note() != null) body.append(page.note()).append(page.noteClipped() ? " [note clipped to 4 KiB]" : "").append("\n\n");body.append("Source record ").append(page.query().row() + 1).append('\n');
        for (var field : page.fields()) {
            try {var name = VariantWire.prefix(owner.summary().columns().get(field.column()).name(), 512);body.append(name.text()).append(name.clipped() ? " [name clipped to 512 bytes]" : "");}catch (java.io.IOException invalid) {throw new IllegalStateException(invalid);}
            body.append(": ").append(field.value()).append(field.clipped() ? " [value clipped to 64 KiB]" : "").append('\n');
        }
        if (page.fields().isEmpty()) body.append("No populated fields in this schema range.\n");text.setText(body.toString());text.setCaretPosition(0);
        status.setText("Source record " + (page.query().row() + 1) + " · schema fields " + (page.query().firstColumn() == page.schemaColumns() ? page.schemaColumns() : page.query().firstColumn() + 1) + "–" + page.nextColumn() + " of " + page.schemaColumns() + ". Only populated fields are shown; hidden table columns are included.");
    }
    boolean stop() {
        ui();var request = active;active = null;if (request == null) return false;request.cancelled = true;if (request.indicator != null) request.indicator.cancel();request.future.completeExceptionally(new CancellationException("Variant detail reading stopped."));status.setText("Detail reading stopped." + (page == null ? "" : " The last completed field page remains available."));controls();return true;
    }
    void clear() {ui();stop();owner = null;row = -1;page = null;history.clear();text.setText("");status.setText("Select a source record to read all populated fields.");controls();}
    private boolean validSource() {return !closed && !project.isDisposed() && file.isValid();}
    private boolean unsaved() {var manager = FileDocumentManager.getInstance();var document = manager.getCachedDocument(file);return document != null && manager.isDocumentUnsaved(document);}
    private void refreshButtons() {previous.setEnabled(active == null && page != null && !history.isEmpty() && validSource());next.setEnabled(active == null && page != null && page.nextColumn() < page.schemaColumns() && validSource());}
    private void controls() {refreshButtons();changed.run();}
    private static String message(Throwable failure) {String value = failure.getMessage();if (value == null) value = failure.getClass().getSimpleName();int end = Math.min(4096, value.length());if (end > 0 && end < value.length() && Character.isHighSurrogate(value.charAt(end - 1))) end--;return value.substring(0, end);}
    private static void ui() {if (!ApplicationManager.getApplication().isDispatchThread()) throw new IllegalStateException("Use variant details on the UI thread.");}
    boolean busy() {return active != null;}
    String text() {return text.getText();}
    String status() {return status.getText();}
    CompletableFuture<Void> completion() {return completion;}
    @Override public void close() {ui();closed = true;clear();}
    private static final class Request {
        final VariantEditorBackend owner;final VariantDetails.Query query;final long stamp;final CompletableFuture<Void> future = new CompletableFuture<>();volatile boolean cancelled;volatile ProgressIndicator indicator;VariantDetails.Page result;Throwable failure;
        Request(VariantEditorBackend owner, VariantDetails.Query query, long stamp) {this.owner = owner;this.query = query;this.stamp = stamp;}
    }
}
