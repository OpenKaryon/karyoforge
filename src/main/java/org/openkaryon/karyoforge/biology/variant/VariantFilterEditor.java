package org.openkaryon.karyoforge.biology.variant;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileChooser.FileChooserFactory;
import com.intellij.openapi.fileChooser.FileSaverDescriptor;
import java.nio.file.Path;
import com.intellij.openapi.fileEditor.DocumentsEditor;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorState;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.util.UserDataHolderBase;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.WrapLayout;
import org.jetbrains.annotations.NotNull;
import org.openkaryon.karyoforge.data.preview.EditorFileContext;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.beans.PropertyChangeListener;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;

/** Lazy, bounded native filtering. Completed pages survive cancellation, reload failures and invalid drafts. */
public final class VariantFilterEditor extends UserDataHolderBase implements DocumentsEditor {
    private final Project project;
    private final VirtualFile file;
    private final VariantEditorBackend.Opener opener;
    private final VariantFilterPresetSettings settings;
    private final JPanel panel = new JPanel(new BorderLayout());
    private final JComponent component;
    private final JTextField condition = new JTextField(), applied = new JTextField();
    private final JTextArea status = text("Variant filter status"), details = text("Variant details");
    private final JPanel presetsPanel = new JPanel();
    private final Map<String, JCheckBox> boxes = new LinkedHashMap<>();
    private List<VariantFilterPresets.Resolution> resolutions = List.of();
    private final Rows model = new Rows();
    private final JBTable table = new JBTable(model);
    private final JButton reload = button("Reload", () -> reload());
    private final JButton apply = button("Apply", () -> applyFilter());
    private final JButton stop = button("Stop", this::stop);
    private final JButton previous = button("Previous page", this::previousPage);
    private final JButton firstPage = button("First page", () -> page(0, model.columns));
    private final JComboBox<String> sortColumn = new JComboBox<>();
    private final JButton ascending = button("Sort ascending", () -> sortBy(sortColumn.getSelectedIndex(), true));
    private final JButton descending = button("Sort descending", () -> sortBy(sortColumn.getSelectedIndex(), false));
    private final JButton sourceOrder = button("Source order", () -> sourceOrder());
    private final JButton next = button("Next page", () -> page(model.next, model.columns));
    private final JButton columns = button("Columns…", this::chooseColumns);
    private final JButton exportVcf = button("Export VCF…", () -> exportDialog(true));
    private final JButton exportTsv = button("Export TSV…", () -> exportDialog(false));
    private final JButton save = button("Save as preset…", this::saveDialog);
    private final JButton manage = button("Manage presets…", this::managePresets);
    private VariantEditorBackend backend;
    private VariantSelection.Handle selection;private VariantOrder.Handle order;
    private Request<?> active;
    private boolean started, disposed;

    public VariantFilterEditor(Project project, VirtualFile file) {this(project, file, VariantEditorBackend::open, VariantFilterPresetSettings.getInstance());}
    VariantFilterEditor(Project project, VirtualFile file, VariantEditorBackend.Opener opener, VariantFilterPresetSettings settings) {
        this.project = project;this.file = file;this.opener = opener;this.settings = settings;
        component = EditorFileContext.wrap(panel, project, file, this);
        condition.getAccessibleContext().setAccessibleName("Filter condition");applied.getAccessibleContext().setAccessibleName("Applied filter");applied.setEditable(false);
        condition.addActionListener(event -> applyFilter());
        var toolbar = new JPanel(new WrapLayout(FlowLayout.LEADING, 4, 2));
        for (var button : List.of(reload, stop, columns, exportVcf, exportTsv, firstPage, previous, next)) toolbar.add(button);
        sortColumn.getAccessibleContext().setAccessibleName("Sort column");sortColumn.setRenderer(literalList());sortColumn.setPrototypeDisplayValue("Annotation column selection");toolbar.add(sortColumn);toolbar.add(ascending);toolbar.add(descending);toolbar.add(sourceOrder);
        panel.add(toolbar, BorderLayout.NORTH);
        var draft = new JPanel(new BorderLayout(4, 2));var label = new JLabel("Condition");label.setLabelFor(condition);draft.add(label, BorderLayout.WEST);draft.add(condition, BorderLayout.CENTER);draft.add(apply, BorderLayout.EAST);
        var filters = new JPanel(new BorderLayout());filters.add(draft, BorderLayout.NORTH);var appliedRow = new JPanel(new BorderLayout(4, 2));var appliedLabel = new JLabel("Applied");appliedLabel.setLabelFor(applied);appliedRow.add(appliedLabel, BorderLayout.WEST);appliedRow.add(applied, BorderLayout.CENTER);filters.add(appliedRow, BorderLayout.SOUTH);
        presetsPanel.setLayout(new BoxLayout(presetsPanel, BoxLayout.Y_AXIS));var presetControls = new JPanel(new WrapLayout(FlowLayout.LEADING));presetControls.add(save);presetControls.add(manage);
        var west = new JPanel(new BorderLayout());west.add(new JBScrollPane(presetsPanel), BorderLayout.CENTER);west.add(presetControls, BorderLayout.SOUTH);
        table.getAccessibleContext().setAccessibleName("Variants");table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        var literal = new DefaultTableCellRenderer();literal.putClientProperty("html.disable", Boolean.TRUE);table.setDefaultRenderer(Object.class, literal);
        var header = new DefaultTableCellRenderer() {
            @Override public java.awt.Component getTableCellRendererComponent(JTable grid, Object value, boolean selected, boolean focused, int row, int column) {
                super.getTableCellRendererComponent(grid, value, selected, focused, row, column);int index = grid.convertColumnIndexToModel(column);if (order != null && index >= 0 && index < model.columns.length && model.columns[index] == order.column()) setText(value + (order.ascending() ? " ↑" : " ↓"));return this;
            }
        };header.putClientProperty("html.disable", Boolean.TRUE);table.getTableHeader().setDefaultRenderer(header);
        table.getTableHeader().addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent event) {int view = table.columnAtPoint(event.getPoint());if (event.getButton() == java.awt.event.MouseEvent.BUTTON1 && view >= 0 && backend != null && active == null) {int column = model.columns[table.convertColumnIndexToModel(view)];sortBy(column, order == null || order.column() != column || !order.ascending());}}
        });
        table.getSelectionModel().addListSelectionListener(event -> {if (!event.getValueIsAdjusting()) showDetails();});
        var rows = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JBScrollPane(table), new JBScrollPane(details));rows.setResizeWeight(.8);
        var center = new JPanel(new BorderLayout());center.add(filters, BorderLayout.NORTH);center.add(rows, BorderLayout.CENTER);
        var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, west, center);split.setDividerLocation(300);panel.add(split, BorderLayout.CENTER);
        status.setRows(3);panel.add(new JBScrollPane(status), BorderLayout.SOUTH);
        report("Select this tab to read the VCF. Filtering uses an owned Java worker; table pages contain at most 100 rows.");refreshPresets();
    }

    @Override public void selectNotify() {if (!started && isValid()) {started = true;reload();}else if (isValid()) refreshPresets();}
    public CompletableFuture<Void> reload() {
        ui();started = true;var rejected = guard();if (rejected != null) return rejected;
        return launch("Read variants", check -> {
            VariantEditorBackend candidate = opener.open(file.toNioPath(), (fraction, rows) -> {}, check);boolean transferred = false;
            try {
                var chosen = candidate.select("", check);var page = candidate.page(chosen, 0, defaultColumns(candidate.summary()), check);check.run();
                transferred = true;return new Loaded(candidate, chosen, null, VariantEditorBackend.View.of(page));
            }finally {if (!transferred) candidate.close();}
        }, loaded -> {
            var old = backend;backend = loaded.backend;selection = loaded.selection;order = null;condition.setText("");applied.setText("");boxes.values().forEach(box -> box.setSelected(false));
            sortColumn.setModel(new DefaultComboBoxModel<>(backend.summary().columns().stream().map(VariantRuntime.Column::name).toArray(String[]::new)));int position = 0;for (int index = 0; index < backend.summary().columns().size(); index++) if (backend.summary().columns().get(index).name().equals("POS")) position = index;sortColumn.setSelectedIndex(position);
            model.summary = backend.summary();model.columns = new int[0];model.show(loaded.page);refreshPresets();if (old != null) old.close();showStatus();
        }, loaded -> loaded.backend.close());
    }
    public CompletableFuture<Void> applyFilter() {
        ui();var rejected = guard();if (rejected != null) return rejected;
        if (backend == null) return reject(new IOException("Read the source before applying a filter."));
        refreshPresets();String expression;
        try {expression = VariantFilterPresets.combine(resolutions.stream().filter(item -> boxes.get(item.preset().id()).isSelected()).toList(), condition.getText());}
        catch (VariantFilter.SyntaxError | IllegalArgumentException invalid) {return reject(invalid);}
        var owner = backend;int[] shown = model.columns.clone();int sortIndex = order == null ? -1 : order.column();boolean sortAscending = order != null && order.ascending();
        return launch("Filter variants", check -> {
            var chosen = owner.select(expression, check);VariantOrder.Handle sorted = null;boolean transferred = false;
            try {if (sortIndex >= 0) sorted = owner.sort(chosen, sortIndex, sortAscending, check);var page = owner.view(chosen, sorted, 0, shown, false, check);check.run();transferred = true;return new Loaded(owner, chosen, sorted, page);}
            finally {if (!transferred) release(owner, chosen, sorted);}
        }, loaded -> {var old = selection;var oldOrder = order;selection = loaded.selection;order = loaded.order;applied.setText(expression);model.show(loaded.page);releaseLater(owner, old, oldOrder);showStatus();}, loaded -> releaseLater(owner, loaded.selection, loaded.order));
    }
    public CompletableFuture<Void> sortBy(int column, boolean up) {
        ui();var rejected = guard();if (rejected != null) return rejected;if (backend == null || selection == null || column < 0 || column >= backend.summary().columns().size()) return reject(new IllegalArgumentException("Choose a sort column from this source."));
        var owner = backend;var chosen = selection;int[] shown = model.columns.clone();
        return launch("Sort complete variant result", check -> {
            var sorted = owner.sort(chosen, column, up, check);boolean transferred = false;
            try {var page = owner.view(chosen, sorted, 0, shown, false, check);check.run();transferred = true;return new Loaded(owner, chosen, sorted, page);}finally {if (!transferred) release(owner, null, sorted);}
        }, loaded -> {var old = order;order = loaded.order;model.show(loaded.page);sortColumn.setSelectedIndex(column);releaseLater(owner, null, old);showStatus();}, loaded -> releaseLater(owner, null, loaded.order));
    }
    public CompletableFuture<Void> sourceOrder() {
        ui();var rejected = guard();if (rejected != null) return rejected;if (backend == null || selection == null) return reject(new IOException("Read the source before choosing its order."));var owner = backend;var chosen = selection;int[] shown = model.columns.clone();
        return launch("Read variant source order", check -> owner.view(chosen, null, 0, shown, false, check), page -> {var old = order;order = null;model.show(page);releaseLater(owner, null, old);showStatus();}, page -> {});
    }
    public CompletableFuture<Void> previousPage() {return page(model.first, model.columns, true);}
    public CompletableFuture<Void> showPage(int first) {return page(first, model.columns);}
    public CompletableFuture<Void> showColumns(int[] shown) {
        ui();if (backend == null || shown == null || shown.length == 0 || shown.length > 256) return reject(new IllegalArgumentException("Select 1 to 256 columns."));
        var seen = new HashSet<Integer>();for (int column : shown) if (column < 0 || column >= backend.summary().columns().size() || !seen.add(column)) return reject(new IllegalArgumentException("Choose distinct columns from this source."));
        return page(0, shown.clone());
    }
    private CompletableFuture<Void> page(int first, int[] shown) {return page(first, shown, false);}
    private CompletableFuture<Void> page(int first, int[] shown, boolean before) {
        ui();var rejected = guard();if (rejected != null) return rejected;
        if (backend == null || selection == null || first < 0 || first > selection.matches()) return reject(new IllegalArgumentException("Choose a page within the current result."));
        var owner = backend;var chosen = selection;var sorted = order;int[] columns = shown.clone();
        return launch("Read variant page", check -> owner.view(chosen, sorted, first, columns, before, check), page -> {model.show(page);showStatus();}, page -> {});
    }
    private void exportDialog(boolean vcf) {
        ui();if (guard() != null || backend == null || selection == null || active != null) return;
        String base = file.getName().replaceFirst("(?i)\\.vcf(?:\\.gz|\\.bgz|\\.bgzf)?$", "");
        var descriptor = new FileSaverDescriptor(vcf ? "Export Variants as VCF" : "Export Variants as TSV",
            vcf ? "Original source-order records; a .gz filename writes BGZF." : "Complete selected columns and matching records in current table order.");
        if (vcf) descriptor.withExtensionFilter("VCF and BGZF files", "vcf", "gz");else descriptor.withExtensionFilter("tsv");
        var target = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project).save(file.getParent().toNioPath(), base + ".filtered." + (vcf ? "vcf" : "tsv"));
        if (target != null) export(target.getFile().toPath(), vcf ? target.getFile().getName().endsWith(".gz") ? VariantExport.Format.BGZF : VariantExport.Format.VCF : VariantExport.Format.TSV);
    }
    public CompletableFuture<Void> export(Path target, VariantExport.Format format) {
        ui();var rejected = guard();if (rejected != null) return rejected;if (backend == null || selection == null) return reject(new IOException("Read the source before exporting variants."));
        var owner = backend;var selected = selection;var sorted = format == VariantExport.Format.TSV ? order : null;long stamp = file.getModificationStamp();
        int[] shown = format == VariantExport.Format.TSV ? java.util.stream.IntStream.range(0, table.getColumnCount()).map(view -> model.columns[table.convertColumnIndexToModel(view)]).toArray() : new int[0];
        return launch("Export variants", check -> owner.export(selected, sorted, shown, format, target, check, () -> ApplicationManager.getApplication().runReadAction(() -> {
            check.run();if (!isValid() || unsaved() || stamp != file.getModificationStamp()) throw new CancellationException("The source changed. Save Text and Reload before exporting variants.");
        })), result -> report("Exported " + result.rows() + " matching records (" + result.bytes() + " bytes) to " + target + "."), result -> {});
    }
    private <T> CompletableFuture<Void> launch(String title, Work<T> work, java.util.function.Consumer<T> accept, java.util.function.Consumer<T> discard) {
        stop(false);var request = new Request<T>(file.getModificationStamp());active = request;report(title + "… The last completed page remains available.");
        new Task.Backgroundable(project, title, true) {
            @Override public void run(@NotNull ProgressIndicator indicator) {
                request.indicator = indicator;Runnable check = () -> {if (request.cancelled || disposed || project.isDisposed()) throw new ProcessCanceledException();indicator.checkCanceled();};
                try {request.result = work.run(check);check.run();}catch (Exception failure) {request.failure = failure;}
            }
            private void done() {
                boolean current = active == request;if (current) active = null;
                boolean changed = isValid() && (unsaved() || request.stamp != file.getModificationStamp());
                if (!current || !isValid() || project.isDisposed() || request.cancelled || changed || request.failure != null) {
                    if (request.result != null) discard.accept(request.result);
                    Throwable error = request.failure != null ? request.failure : new CancellationException("Variant operation stopped or replaced.");
                    if (current && isValid() && !project.isDisposed()) report(changed ? "The source changed. Save Text and Reload; the last completed page remains available." : "Variant operation failed or stopped: " + message(error) + "\nThe last completed page remains available.");
                    request.future.completeExceptionally(error);
                }else {accept.accept(request.result);request.future.complete(null);}
                if (isValid() && !project.isDisposed()) controls();
            }
            @Override public void onSuccess() {done();}
            @Override public void onCancel() {request.cancelled = true;done();}
            @Override public void onThrowable(@NotNull Throwable error) {request.failure = error;done();}
        }.queue();return request.future;
    }
    private CompletableFuture<Void> guard() {
        if (!isValid() || project.isDisposed()) return reject(new CancellationException("Variant editor closed."));
        if (unsaved()) return reject(new IOException("Save the Text editor before reading variants or applying a filter."));return null;
    }
    private boolean unsaved() {var manager = FileDocumentManager.getInstance();var document = manager.getCachedDocument(file);return document != null && manager.isDocumentUnsaved(document);}
    private CompletableFuture<Void> reject(Throwable error) {if (isValid() && !project.isDisposed()) report(message(error));return CompletableFuture.failedFuture(error);}
    private static String message(Throwable error) {String text = error.getMessage();if (text == null) text = error.getClass().getSimpleName();int end = Math.min(4096, text.length());if (end < text.length() && end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) end--;return text.substring(0, end);}
    private static void ui() {if (!ApplicationManager.getApplication().isDispatchThread()) throw new IllegalStateException("Use the variant editor on the UI thread.");}
    public void stop() {ui();stop(true);}
    private void stop(boolean notify) {
        var request = active;active = null;if (request == null) return;request.cancelled = true;if (request.indicator != null) request.indicator.cancel();
        request.future.completeExceptionally(new CancellationException("Variant operation stopped or replaced."));if (notify && isValid()) report("Stopped. The last completed page remains available.");
    }
    private static void release(VariantEditorBackend owner, VariantSelection.Handle chosen, VariantOrder.Handle order) {
        if (order != null) try {owner.release(order);}catch (IOException | CancellationException ignored) { /* Closing the source session reclaims retained orders. */ }
        if (chosen != null) try {owner.release(chosen);}catch (IOException | CancellationException ignored) { /* Closing the source session reclaims retained selections. */ }
    }
    private static void releaseLater(VariantEditorBackend owner, VariantSelection.Handle chosen, VariantOrder.Handle order) {if (chosen != null || order != null) Thread.ofVirtual().name("karyoforge-variant-view-release").start(() -> release(owner, chosen, order));}

    public void refreshPresets() {
        ui();var selected = new HashSet<String>();boxes.forEach((id, box) -> {if (box.isSelected()) selected.add(id);});boxes.clear();presetsPanel.removeAll();
        var catalog = settings.presets();resolutions = backend == null ? catalog.stream().map(preset -> new VariantFilterPresets.Resolution(preset, null)).toList() : VariantFilterPresets.resolveAll(catalog, backend.summary());
        for (var resolution : resolutions) {
            var box = new JCheckBox(resolution.preset().name());box.putClientProperty("html.disable", Boolean.TRUE);box.setEnabled(resolution.available());box.setSelected(resolution.available() && selected.contains(resolution.preset().id()));
            box.getAccessibleContext().setAccessibleDescription(resolution.available() ? "Combined with the other selected presets using AND." : "Required source fields are unavailable or no alternative has valid syntax.");boxes.put(resolution.preset().id(), box);presetsPanel.add(box);
        }
        presetsPanel.revalidate();presetsPanel.repaint();controls();
    }
    public VariantFilterPresets.Preset savePreset(String name) throws VariantFilter.SyntaxError {
        ui();String expression = VariantFilterPresets.combine(resolutions.stream().filter(item -> boxes.get(item.preset().id()).isSelected()).toList(), condition.getText());var saved = settings.save(name, expression);refreshPresets();return saved;
    }
    public void removePreset(String id) {ui();settings.remove(id);refreshPresets();}
    private void saveDialog() {
        String name = Messages.showInputDialog(project, "Name for the selected presets and condition", "Save Variant Preset", null);if (name == null) return;
        try {savePreset(name);}catch (VariantFilter.SyntaxError | IllegalArgumentException error) {report(message(error));}
    }
    private void managePresets() {
        var snapshot = settings.presets();var list = new JList<>(snapshot.stream().map(VariantFilterPresets.Preset::name).toArray(String[]::new));list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);list.setCellRenderer(literalList());
        var content = new JPanel(new BorderLayout());content.add(new JBScrollPane(list), BorderLayout.CENTER);content.setPreferredSize(new Dimension(480, 340));
        var buttons = new JPanel(new FlowLayout(FlowLayout.LEADING));content.add(buttons, BorderLayout.SOUTH);
        var dialog = new NativeDialog(project, "Manage Variant Presets", content);
        buttons.add(button("Edit…", () -> {
            int index = list.getSelectedIndex();if (index < 0) return;var edit = new VariantPresetDialog(project, snapshot.get(index));if (!edit.showAndGet()) return;
            try {
                var changed = new ArrayList<>(snapshot);changed.set(index, edit.edited());
                if (!settings.replace(snapshot, changed)) throw new IllegalArgumentException("Presets changed in another editor. Reopen Manage presets.");dialog.close(DialogWrapper.OK_EXIT_CODE);refreshPresets();
            }catch (VariantFilter.SyntaxError | IllegalArgumentException error) {report(message(error));}
        }));
        buttons.add(button("Remove", () -> {
            int index = list.getSelectedIndex();if (index < 0) return;var changed = new ArrayList<>(snapshot);changed.remove(index);
            if (!settings.replace(snapshot, changed)) {report("Presets changed in another editor. Reopen Manage presets.");return;}dialog.close(DialogWrapper.OK_EXIT_CODE);refreshPresets();
        }));
        buttons.add(button("Restore defaults", () -> {
            if (!settings.replace(snapshot, VariantFilterPresets.defaults())) {report("Presets changed in another editor. Reopen Manage presets.");return;}dialog.close(DialogWrapper.OK_EXIT_CODE);refreshPresets();
        }));dialog.showAndGet();
    }
    private static DefaultListCellRenderer literalList() {var renderer = new DefaultListCellRenderer();renderer.putClientProperty("html.disable", Boolean.TRUE);return renderer;}
    private void chooseColumns() {
        if (backend == null) return;var names = backend.summary().columns().stream().map(VariantRuntime.Column::name).toArray(String[]::new);var list = new JList<>(names);list.setCellRenderer(literalList());list.setSelectedIndices(model.columns);
        var content = new JPanel(new BorderLayout());content.add(new JLabel("Select 1 to 256 columns; drag table headers to reorder."), BorderLayout.NORTH);content.add(new JBScrollPane(list), BorderLayout.CENTER);content.setPreferredSize(new Dimension(480, 400));
        if (new NativeDialog(project, "Variant Columns", content).showAndGet()) showColumns(list.getSelectedIndices());
    }
    private static int[] defaultColumns(VariantRuntime.Summary summary) {
        var selected = new LinkedHashSet<Integer>();for (int index = 0; index < Math.min(8, summary.columns().size()); index++) selected.add(index);
        for (var aliases : List.of(List.of("SYMBOL", "Gene_Name"), List.of("Consequence", "Annotation"), List.of("IMPACT", "Annotation_Impact"), List.of("HGVSc", "HGVS.c"), List.of("HGVSp", "HGVS.p"), List.of("gnomAD_max_AF"), List.of("clinvar_ClinicalSignificance", "CLNSIG", "ClinVar_CLNSIG", "CLIN_SIG"), List.of("SpliceAI_max"), List.of("REVEL", "REVEL_score"), List.of("am_pathogenicity", "AlphaMissense_score", "AlphaMissense"), List.of("CADD_PHRED"))) {
            boolean found = false;for (String alias : aliases) {for (int index = 0; index < summary.columns().size(); index++) if (summary.columns().get(index).name().equalsIgnoreCase(alias)) {selected.add(index);found = true;break;}if (found) break;}
        }return selected.stream().mapToInt(Integer::intValue).toArray();
    }
    private void showDetails() {
        int row = table.getSelectedRow();if (row < 0 || row >= model.rows.size()) {details.setText("");return;}var item = model.rows.get(table.convertRowIndexToModel(row));var text = new StringBuilder("Source record ").append(item.index() + 1).append('\n');
        for (int view = 0; view < table.getColumnCount(); view++) {int column = table.convertColumnIndexToModel(view);var value = item.cells().get(column);text.append(model.getColumnName(column)).append(": ").append(value.text() == null ? "(missing)" : value.text()).append(value.clipped() ? " [clipped to 4 KiB]" : "").append('\n');}
        if (item.note() != null) text.append("Transcript: ").append(item.note()).append(item.noteClipped() ? " [clipped to 4 KiB]" : "");details.setText(text.toString());details.setCaretPosition(0);
    }
    private void showStatus() {
        var summary = backend.summary();table.getTableHeader().repaint();report(selection.matches() + " / " + summary.rows() + " matching records · showing " + (model.rows.isEmpty() ? 0 : model.first + 1) + "–" + model.next + "\n" + (summary.warning() == null ? "" : summary.warning() + (summary.warningClipped() ? " [clipped]" : "")) + String.join("\n", settings.loadWarnings()) + "\nOrder: " + (order == null ? "source" : summary.columns().get(order.column()).name() + (order.ascending() ? " ascending" : " descending")));
    }
    private void report(String message) {status.setText(message);status.setCaretPosition(0);controls();}
    private void controls() {
        boolean ready = backend != null && active == null && isValid();exportVcf.setEnabled(ready);exportTsv.setEnabled(ready);sortColumn.setEnabled(ready);ascending.setEnabled(ready);descending.setEnabled(ready);sourceOrder.setEnabled(ready && order != null);firstPage.setEnabled(ready && model.first > 0);apply.setEnabled(ready);columns.setEnabled(ready);save.setEnabled(ready);manage.setEnabled(active == null && isValid());reload.setEnabled(isValid());stop.setEnabled(active != null);previous.setEnabled(ready && model.first > 0);next.setEnabled(ready && selection != null && model.next < selection.matches());
    }
    private static JButton button(String title, Runnable action) {var button = new JButton(title);button.addActionListener(event -> action.run());return button;}
    private static JTextArea text(String name) {var area = new JTextArea();area.setEditable(false);area.setLineWrap(true);area.getAccessibleContext().setAccessibleName(name);return area;}
    public boolean busy() {return active != null;}
    public int matches() {return selection == null ? 0 : selection.matches();}
    public String statusText() {return status.getText();}
    public JTextField condition() {return condition;}
    public String appliedFilter() {return applied.getText();}
    public JBTable table() {return table;}
    public List<JCheckBox> presets() {return List.copyOf(boxes.values());}
    public String detailsText() {return details.getText();}
    @Override public @NotNull JComponent getComponent() {return component;}
    @Override public JComponent getPreferredFocusedComponent() {return condition;}
    @Override public @NotNull String getName() {return "Variant Filter";}
    @Override public VirtualFile getFile() {return file;}
    @Override public void setState(@NotNull FileEditorState state) {}
    @Override public boolean isModified() {return false;}
    @Override public boolean isValid() {return !disposed && file.isValid();}
    @Override public Document @NotNull [] getDocuments() {return Document.EMPTY_ARRAY;}
    @Override public void addPropertyChangeListener(@NotNull PropertyChangeListener listener) {}
    @Override public void removePropertyChangeListener(@NotNull PropertyChangeListener listener) {}
    @Override public void dispose() {disposed = true;stop(false);if (backend != null) backend.close();backend = null;selection = null;order = null;model.rows = List.of();model.summary = null;panel.removeAll();}
    private record Loaded(VariantEditorBackend backend, VariantSelection.Handle selection, VariantOrder.Handle order, VariantEditorBackend.View page) {}
    @FunctionalInterface private interface Work<T> {T run(Runnable cancellation) throws Exception;}
    private static final class Request<T> {final long stamp;final CompletableFuture<Void> future = new CompletableFuture<>();volatile boolean cancelled;volatile ProgressIndicator indicator;T result;Throwable failure;Request(long stamp) {this.stamp = stamp;}}
    private static final class NativeDialog extends DialogWrapper {
        private final JComponent content;
        NativeDialog(Project project, String title, JComponent content) {super(project);this.content = content;setTitle(title);init();}
        @Override protected JComponent createCenterPanel() {return content;}
    }
    private static final class Rows extends AbstractTableModel {
        VariantRuntime.Summary summary;int[] columns = new int[0];List<VariantRuntime.Row> rows = List.of();int first, next;
        void show(VariantEditorBackend.View page) {boolean changed = !Arrays.equals(columns, page.columns());columns = page.columns();rows = page.rows();first = page.first();next = page.next();if (changed) fireTableStructureChanged();else fireTableDataChanged();}
        @Override public int getRowCount() {return rows.size();}
        @Override public int getColumnCount() {return columns.length;}
        @Override public String getColumnName(int column) {return summary.columns().get(columns[column]).name();}
        @Override public Object getValueAt(int row, int column) {String value = rows.get(row).cells().get(column).text();return value == null ? "" : value;}
        @Override public boolean isCellEditable(int row, int column) {return false;}
    }
}
