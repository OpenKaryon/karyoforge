package org.openkaryon.karyoforge.notebook.editor;

import com.google.gson.JsonArray;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.command.undo.UndoUtil;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.DocumentsEditor;
import com.intellij.openapi.fileEditor.FileEditorState;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.fileTypes.PlainTextFileType;
import com.intellij.openapi.fileTypes.UnknownFileType;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.UserDataHolderBase;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.WrapLayout;
import com.jetbrains.python.PythonFileType;
import org.jetbrains.annotations.NotNull;
import org.openkaryon.karyoforge.notebook.model.CellType;
import org.openkaryon.karyoforge.notebook.model.NotebookDocument;
import org.openkaryon.karyoforge.notebook.model.NotebookFormatException;
import org.openkaryon.karyoforge.notebook.runtime.NotebookKernelSession;

import javax.swing.*;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Dimension;
import java.beans.PropertyChangeListener;
import java.beans.PropertyChangeSupport;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.function.Consumer;

/** Native cell projections commit validated edits to the authoritative JSON Document. */
public final class NotebookEditor extends UserDataHolderBase implements DocumentsEditor {
    private static final long MAX_FILE_BYTES = 32L * 1024 * 1024;
    private static final int PAGE_SIZE = 20;
    private static final int MAX_SOURCE_PREVIEW = 200_000;
    private final Project project;
    private final VirtualFile file;
    private final Document document;
    private final JPanel component = new JPanel(new BorderLayout());
    private final JPanel cells = new JPanel();
    private final JLabel status = new JLabel();
    private final JLabel pageLabel = new JLabel();
    private final JButton previous = new JButton("Previous cells");
    private final JButton next = new JButton("Next cells");
    private final List<Editor> sourceEditors = new ArrayList<>();
    private final PropertyChangeSupport changes = new PropertyChangeSupport(this);
    private final List<Disposable> sourceLifetimes = new ArrayList<>();
    private final Map<String, Editor> cellEditors = new LinkedHashMap<>();
    private final JScrollPane page = new JScrollPane(cells);
    private final NotebookCellFocus focus = new NotebookCellFocus(cellEditors, page);
    private final List<JButton> editingButtons = new ArrayList<>();
    private final Map<String, NotebookMarkdownPreview> markdownPreviews = new LinkedHashMap<>();
    private NotebookKernelController execution;
    private org.openkaryon.karyoforge.notebook.runtime.NotebookRuntimePanel runtime;
    private final NotebookPythonCells pythonCells;
    private final JButton runAll = new JButton("Run All");
    private final JButton stopKernel = new JButton("Stop");
    private final JButton restartKernel = new JButton("Restart kernel");
    private final JButton shutdownKernel = new JButton("Shutdown kernel");
    private boolean applyingExecution;
    private final Map<String, org.openkaryon.karyoforge.notebook.runtime.NotebookOutputBuffer.Snapshot> liveOutputs = new LinkedHashMap<>();
    private final NotebookWidgetState widgets = new NotebookWidgetState();
    private boolean widgetSaveScheduled;
    private final NotebookWidgetView.ImageBudget widgetImages = new NotebookWidgetView.ImageBudget();
    private static final int MAX_WIDGET_ROOTS = 32;
    private final Map<String, RenderedOutput> renderedOutputs = new LinkedHashMap<>();
    private final NotebookPreviewQueue previewQueue = new NotebookPreviewQueue();
    private record RenderedOutput(JsonArray values, List<NotebookWidgetView> views, int imageCount,
                                  NotebookPreviewQueue.Group previews) {
        void release() {
            previews.release();
            views.forEach(NotebookWidgetView::release);
        }
    }
    private final Map<String, JPanel> outputHosts = new LinkedHashMap<>();
    private final Map<String, JPanel> codePanels = new LinkedHashMap<>();
    private final Map<String, JButton> runButtons = new LinkedHashMap<>();
    private final NotebookInputPanel input = new NotebookInputPanel(() -> { if (execution != null) execution.stop(); });
    private NotebookDocument notebook;
    private long renderedStamp;
    private boolean committing;
    private int pageStart;
    private long generation;
    private boolean dirty = true;
    private boolean selected = true;
    private boolean disposed;

    public NotebookEditor(Project project, VirtualFile file) {
        this.project = project;
        this.file = file;
        document = file.getLength() > MAX_FILE_BYTES ? null : FileDocumentManager.getInstance().getDocument(file);
        cells.setLayout(new BoxLayout(cells, BoxLayout.Y_AXIS));
        page.getAccessibleContext().setAccessibleName("Notebook page");
        var toolbar = actions();
        toolbar.add(runAll);
        toolbar.add(stopKernel);
        var settings = new JButton("Kernel settings");
        settings.getAccessibleContext().setAccessibleName("Notebook kernel settings");
        toolbar.add(settings);
        toolbar.add(addCellButton("Add Code", CellType.CODE));
        toolbar.add(addCellButton("Add Markdown", CellType.MARKDOWN));
        toolbar.add(addCellButton("Add Raw", CellType.RAW));
        toolbar.getAccessibleContext().setAccessibleName("Notebook actions");
        status.putClientProperty("html.disable", true);
        status.getAccessibleContext().setAccessibleName("Notebook edit status");
        previous.addActionListener(event -> { pageStart = Math.max(0, pageStart - PAGE_SIZE); render(); });
        next.addActionListener(event -> { pageStart += PAGE_SIZE; render(); });
        runAll.addActionListener(event -> execution.runAll());
        stopKernel.addActionListener(event -> execution.stop());
        restartKernel.addActionListener(event -> execution.restart());
        shutdownKernel.addActionListener(event -> execution.shutdown("Kernel session closed. Run explicitly to open another session."));
        runtime = new org.openkaryon.karyoforge.notebook.runtime.NotebookRuntimePanel(project, file);
        toolbar.add(runtime.selectionSummary(), 3);
        toolbar.add(previous);
        toolbar.add(pageLabel);
        toolbar.add(next);
        var kernelPanel = new JPanel(new BorderLayout());
        var lifecycle = actions();
        lifecycle.add(restartKernel);
        lifecycle.add(shutdownKernel);
        kernelPanel.add(runtime, BorderLayout.CENTER);
        kernelPanel.add(lifecycle, BorderLayout.SOUTH);
        kernelPanel.getAccessibleContext().setAccessibleName("Notebook kernel options");
        kernelPanel.setVisible(false);
        settings.addActionListener(event -> {
            kernelPanel.setVisible(!kernelPanel.isVisible());
            settings.setText(kernelPanel.isVisible() ? "Hide kernel settings" : "Kernel settings");
            component.revalidate();
            component.repaint();
        });
        Disposer.register(this, runtime);
        pythonCells = new NotebookPythonCells(project, file, runtime, () -> {
            if (!disposed && !dirty && notebook != null) render();
        });
        Disposer.register(this, pythonCells);
        var header = new JPanel(new BorderLayout());
        header.add(toolbar, BorderLayout.NORTH);
        header.add(kernelPanel, BorderLayout.CENTER);
        component.add(header, BorderLayout.NORTH);
        component.add(page, BorderLayout.CENTER);
        var footer = new JPanel(new BorderLayout());
        footer.add(status, BorderLayout.NORTH);
        footer.add(input, BorderLayout.CENTER);
        component.add(footer, BorderLayout.SOUTH);
        Disposer.register(this, input);
        component.getAccessibleContext().setAccessibleName("KaryoForge notebook");
        if (document != null) {
            document.addDocumentListener(new DocumentListener() {
                @Override public void documentChanged(@NotNull DocumentEvent event) {
                    changes.firePropertyChange(FileEditor.getPropModified(), null, isModified());
                    if (committing) return;
                    if (execution != null) execution.invalidate();
                    dirty = true;
                    long expected = ++generation;
                    ApplicationManager.getApplication().invokeLater(() -> {
                        if (!disposed && !project.isDisposed() && selected && generation == expected) reload();
                    });
                }
            }, this);
        }
        execution = new NotebookKernelController(project, file, () -> notebook, status::setText, this::refreshExecutionView,
                (id, result) -> {
                    applyingExecution = true;
                    try {
                        boolean saved = edit("Update notebook execution", model -> {
                            model.setExecution(id, result.count(), result.outputs());
                            if (widgets.hasChanges() || NotebookWidgetState.containsView(result.outputs())) appendWidgetState(model);
                        }, false);
                        if (saved) {
                            widgets.saved();
                            status.setText("Cell execution finished: " + result.status() + ". Ctrl+S saves the result.");
                        }
                        return saved;
                    } finally { applyingExecution = false; }
                }, (id, output) -> { liveOutputs.put(id, output); refreshExecutionView(); },
                request -> { if (request == null) input.clear(); else input.showRequest(request); },
                () -> { liveOutputs.clear(); input.clear(); refreshExecutionView(); }, runtime::serverConnection, runtime::serverSelected,
                this::applyWidgetEvents, () -> { if (widgets.disconnect()) refreshWidgetViews(); });
        Disposer.register(this, execution);
        runtime.setSelectionChanged(() -> {
            execution.shutdown("Notebook runtime changed. The previous kernel session was closed.");
            render();
        });
        reload();
    }

    private void reload() {
        if (disposed) return;
        generation++;
        dirty = false;
        notebook = null;
        if (document == null || FileDocumentManager.getInstance().isPartialPreviewOfALargeFile(document)) {
            showError("Notebook preview exceeds its 32 MiB file bound. Use the native Text editor to inspect the source.");
            return;
        }
        try {
            notebook = NotebookDocument.parse(document.getText());
            widgets.load(notebook.metadata());
            renderedStamp = document.getModificationStamp();
            status.setText("Ready. Cell edits and JSON share native Save and Undo/Redo.");
            render();
        } catch (NotebookFormatException failure) {
            showError(failure.getMessage() + " Open the Text view to inspect or repair the original JSON.");
        }
    }

    private FileType codeType() {
        var spec = runtime.selectedKernel();
        if (!runtime.serverSelected() && spec.name().isEmpty()) return PythonFileType.INSTANCE;
        String language = runtime.serverSelected() ? runtime.serverLanguage() : spec.language();
        String extension = switch (language.toLowerCase(java.util.Locale.ROOT)) {
            case "python" -> "py";
            case "bash", "sh", "shell" -> "sh";
            case "javascript", "js" -> "js";
            case "typescript" -> "ts";
            case "r" -> "r";
            case "julia" -> "jl";
            case "ruby" -> "rb";
            default -> "";
        };
        if (extension.isEmpty()) return PlainTextFileType.INSTANCE;
        var type = FileTypeManager.getInstance().getFileTypeByExtension(extension);
        return type == UnknownFileType.INSTANCE ? PlainTextFileType.INSTANCE : type;
    }

    private static JPanel actions() {
        return new JPanel(new WrapLayout(FlowLayout.LEADING, JBUI.scale(4), JBUI.scale(2)));
    }

    private void render() {
        focus.capture();
        clearSourceEditors();
        cells.removeAll();
        updateEditingButtons();
        if (notebook == null) return;
        pythonCells.select();
        int size = notebook.cells().size();
        pageStart = size == 0 ? 0 : Math.min(pageStart, (size - 1) / PAGE_SIZE * PAGE_SIZE);
        int end = Math.min(size, pageStart + PAGE_SIZE);
        previous.setEnabled(pageStart > 0);
        next.setEnabled(end < size);
        previous.setVisible(size > PAGE_SIZE);
        next.setVisible(size > PAGE_SIZE);
        pageLabel.setText(size == 0 ? "No cells" : "Cells " + (pageStart + 1) + "–" + end + " of " + size);
        for (int index = pageStart; index < end; index++) {
            NotebookDocument.Cell cell = notebook.cellAt(index);
            var panel = new JPanel(new BorderLayout());
            String kind = switch (cell.type()) {
                case CODE -> "Code";
                case MARKDOWN -> "Markdown";
                case RAW -> "Raw";
                case UNKNOWN -> "Unsupported cell type";
            };
            String count = cell.type() == CellType.CODE ? " · In [" + (cell.executionCount() == null ? " " : cell.executionCount()) + "]" : "";
            panel.setBorder(BorderFactory.createTitledBorder("Cell " + (index + 1) + " · " + kind + count));
            panel.add(cellControls(cell, index), BorderLayout.NORTH);
            if (cell.type() == CellType.UNKNOWN) {
                panel.add(new JLabel("This cell is preserved read-only. Inspect its data in the Text view."), BorderLayout.CENTER);
            } else {
                String source = StringUtil.convertLineSeparators(cell.source());
                boolean truncated = source.length() > MAX_SOURCE_PREVIEW;
                if (truncated) source = source.substring(0, MAX_SOURCE_PREVIEW) + "\n[Source preview limited; full source remains in JSON.]";
                var type = switch (cell.type()) {
                    case CODE -> codeType();
                    case MARKDOWN -> FileTypeManager.getInstance().getFileTypeByExtension("md");
                    default -> PlainTextFileType.INSTANCE;
                };
                Document projection = type == PythonFileType.INSTANCE && !truncated
                        ? pythonCells.source(source) : EditorFactory.getInstance().createDocument(source);
                UndoUtil.disableUndoFor(projection);
                projection.putUserData(UndoManager.ORIGINAL_DOCUMENT, document);
                boolean editable = canWrite() && cell.isEditable() && !truncated;
                Editor viewer = EditorFactory.getInstance().createEditor(projection, project, type, !editable);
                sourceEditors.add(viewer);
                cellEditors.put(cell.id(), viewer);
                focus.track(cell.id(), viewer);
                if (editable) {
                    Disposable lifetime = Disposer.newDisposable("KaryoForge notebook cell");
                    Disposer.register(this, lifetime);
                    sourceLifetimes.add(lifetime);
                    if (cell.type() == CellType.CODE) {
                        var run = runButtons.get(cell.id());
                        new NotebookRunCellAction(viewer.getContentComponent(), lifetime,
                                () -> !viewer.isDisposed() && runButtons.get(cell.id()) == run && runnable(run),
                                () -> run.doClick(0));
                    }
                    projection.addDocumentListener(new DocumentListener() {
                        @Override public void documentChanged(@NotNull DocumentEvent event) {
                            if (disposed || committing || UndoManager.getInstance(project).isUndoOrRedoInProgress()) return;
                            if (edit("Edit notebook cell", model -> model.setSource(cell.id(), projection.getText()), false)) {
                                var preview = markdownPreviews.get(cell.id());
                                if (preview != null) preview.showSource(projection.getText());
                            }
                        }
                    }, lifetime);
                }
                viewer.getSettings().setLineNumbersShown(true);
                viewer.getSettings().setAdditionalLinesCount(0);
                viewer.getComponent().setPreferredSize(new Dimension(JBUI.scale(720),
                        Math.min(JBUI.scale(320), Math.max(JBUI.scale(60),
                                viewer.getLineHeight() * Math.min(15, viewer.getDocument().getLineCount()) + JBUI.scale(20)))));
                viewer.getContentComponent().getAccessibleContext().setAccessibleName(kind + " cell " + (index + 1) + " source");
                panel.add(viewer.getComponent(), BorderLayout.CENTER);
                if (cell.type() == CellType.MARKDOWN) {
                    var preview = new NotebookMarkdownPreview();
                    preview.showSource(source);
                    markdownPreviews.put(cell.id(), preview);
                    var scroll = new JScrollPane(preview);
                    scroll.setPreferredSize(new Dimension(720, Math.min(300, Math.max(60, preview.getPreferredSize().height + 8))));
                    panel.add(scroll, BorderLayout.SOUTH);
                }
                if (cell.type() == CellType.CODE) {
                    var host = new JPanel(new BorderLayout());
                    outputHosts.put(cell.id(), host);
                    codePanels.put(cell.id(), panel);
                    panel.add(host, BorderLayout.SOUTH);
                }
            }
            cells.add(panel);
        }
        if (size == 0) cells.add(new JLabel("Add a Code, Markdown or Raw cell, or edit the complete JSON in the Text view."));
        refreshExecutionView();
        focus.restore();
        cells.revalidate();
        cells.repaint();
    }

    private void refreshExecutionView() {
        if (disposed) return;
        updateEditingButtons();
        if (notebook == null) return;
        var previews = new NotebookOutputPreview();
        var changedOutputs = new LinkedHashMap<String, JsonArray>();
        int[] widgetSlots = {MAX_WIDGET_ROOTS};
        for (String id : outputHosts.keySet()) {
            var live = liveOutputs.get(id);
            var rendered = renderedOutputs.get(id);
            var values = live == null ? notebook.cell(id).outputs() : live.outputs();
            if (rendered == null || !values.equals(rendered.values())) {
                if (rendered != null) rendered.release();
                changedOutputs.put(id, values);
            } else {
                previews.reserveImages(rendered.imageCount());
                widgetSlots[0] -= rendered.views().size();
            }
        }
        for (var entry : outputHosts.entrySet()) {
            String id = entry.getKey();
            var cell = notebook.cell(id);
            JPanel host = entry.getValue();
            var values = changedOutputs.get(id);
            if (values != null) {
                host.removeAll();
                var views = new ArrayList<NotebookWidgetView>();
                var group = previewQueue.new Group(() -> resizeOutput(host));
                int before = previews.remainingImages();
                if (!values.isEmpty()) {
                    var saved = previews.create(values, widgetId -> {
                        if (widgetSlots[0] <= 0 || !NotebookWidgetState.validId(widgetId)) return null;
                        widgetSlots[0]--;
                        var view = new NotebookWidgetView(widgets, execution::sendWidget, widgetId, widgetImages);
                        views.add(view);
                        return view;
                    }, group);
                    var scroll = new JScrollPane(saved);
                    scroll.setPreferredSize(new Dimension(720, Math.min(300, Math.max(40, saved.getPreferredSize().height + 8))));
                    host.add(scroll, BorderLayout.CENTER);
                }
                renderedOutputs.put(id, new RenderedOutput(values, views, before - previews.remainingImages(), group));
                host.revalidate();
                host.repaint();
            }
            String count = execution != null && id.equals(execution.activeCell()) ? "*" : cell.executionCount() == null ? " " : cell.executionCount().toString();
            codePanels.get(id).setBorder(BorderFactory.createTitledBorder("Cell " + (notebook.indexOf(id) + 1) + " · Code · In [" + count + "]"));
        }
        cells.revalidate(); cells.repaint();
    }

    private void applyWidgetEvents(List<NotebookKernelSession.WidgetEvent> events) {
        boolean redraw = false;
        String warning = null;
        for (var event : events) {
            if ("limited".equals(event.type())) {
                warning = "Widget updates exceeded the transport limit. The last available state is shown.";
                continue;
            }
            try { redraw |= widgets.accept(event); }
            catch (IllegalArgumentException | IllegalStateException invalid) {
                warning = "Widget update could not be applied. The previous state was kept.";
            }
        }
        if (redraw) refreshWidgetViews();
        if (!widgetSaveScheduled && widgetSaveReady()) {
            widgetSaveScheduled = true;
            ApplicationManager.getApplication().invokeLater(() -> {
                widgetSaveScheduled = false;
                if (!widgetSaveReady()) return;
                applyingExecution = true;
                try {
                    if (edit("Update notebook widgets", this::appendWidgetState, false)) widgets.saved();
                } finally { applyingExecution = false; }
            }, ModalityState.nonModal());
        }
        if (warning != null) status.setText(warning);
    }

    private boolean widgetSaveReady() {
        return !disposed && !project.isDisposed() && !dirty && canWrite() && widgets.hasChanges()
                && !execution.isBusy() && !execution.widgetPending();
    }

    private void appendWidgetState(NotebookDocument model) {
        var outputs = model.cells().stream().filter(cell -> cell.type() == CellType.CODE).map(NotebookDocument.Cell::outputs).toList();
        model.setMetadata(widgets.metadata(model.metadata(), outputs));
    }

    private void refreshWidgetViews() {
        for (var entry : renderedOutputs.entrySet()) {
            var output = outputHosts.get(entry.getKey());
            for (var view : entry.getValue().views()) view.refresh();
            resizeOutput(output);
        }
    }

    private static void resizeOutput(JPanel output) {
        if (output != null && output.getComponentCount() == 1 && output.getComponent(0) instanceof JScrollPane scroll) {
            var content = scroll.getViewport().getView();
            scroll.setPreferredSize(new Dimension(720, Math.min(300, Math.max(40, content.getPreferredSize().height + 8))));
            output.revalidate();
            output.repaint();
        }
    }

    private void showError(String message) {
        clearSourceEditors();
        cells.removeAll();
        previous.setEnabled(false);
        next.setEnabled(false);
        previous.setVisible(false);
        next.setVisible(false);
        pageLabel.setText("Notebook source retained");
        updateEditingButtons();
        var text = new JTextArea(message);
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.getAccessibleContext().setAccessibleName("Notebook source error");
        cells.add(text);
        status.setText("No notebook content was replaced.");
        cells.revalidate();
        cells.repaint();
    }

    private boolean canWrite() {
        return notebook != null && document != null && document.isWritable() && file.isWritable();
    }

    private void updateEditingButtons() {
        runAll.setEnabled(canWrite() && execution != null && execution.canQueueCells());
        stopKernel.setEnabled(execution != null && execution.canStop());
        restartKernel.setEnabled(canWrite() && execution != null);
        shutdownKernel.setEnabled(execution != null && (execution.isBusy() || execution.hasSession()));
        for (var run : runButtons.values()) run.setEnabled(canWrite() && execution != null && execution.canQueueCells());
        for (JButton button : editingButtons) button.setEnabled(canWrite());
    }

    private JButton addCellButton(String title, CellType type) {
        var button = new JButton(title);
        editingButtons.add(button);
        button.addActionListener(event -> {
            if (edit(title, model -> model.addCell(type), false)) {
                pageStart = (notebook.cells().size() - 1) / PAGE_SIZE * PAGE_SIZE;
                render();
                focusCell(notebook.cellAt(notebook.cells().size() - 1).id());
            }
        });
        return button;
    }

    private JComponent cellControls(NotebookDocument.Cell cell, int index) {
        var controls = actions();
        controls.getAccessibleContext().setAccessibleName("Cell " + (index + 1) + " actions");
        CellType[] kinds = {CellType.CODE, CellType.MARKDOWN, CellType.RAW};
        var type = new JComboBox<>(new String[]{"Code", "Markdown", "Raw"});
        type.getAccessibleContext().setAccessibleName("Cell " + (index + 1) + " type");
        int selectedKind = -1;
        for (int item = 0; item < kinds.length; item++) if (kinds[item] == cell.type()) selectedKind = item;
        type.setSelectedIndex(selectedKind);
        type.setEnabled(canWrite() && cell.isEditable());
        type.addActionListener(event -> {
            int choice = type.getSelectedIndex();
            if (disposed || choice < 0 || kinds[choice] == notebook.cell(cell.id()).type()) return;
            if (edit("Change notebook cell type", model -> model.setCellType(cell.id(), kinds[choice]), true)) focusCell(cell.id());
        });
        controls.add(type);
        var more = cellButton("More", "Show move, delete and output actions for this cell");
        more.getAccessibleContext().setAccessibleName("Cell " + (index + 1) + " options");
        controls.add(more);
        var extra = new ArrayList<JButton>();
        var up = cellButton("↑", "Move up");
        up.getAccessibleContext().setAccessibleName("Move cell " + (index + 1) + " up");
        up.setEnabled(canWrite() && cell.isEditable() && index > 0);
        up.addActionListener(event -> {
            if (edit("Move notebook cell", model -> model.moveCell(cell.id(), model.indexOf(cell.id()) - 1), true)) focusCell(cell.id());
        });
        extra.add(up);
        var down = cellButton("↓", "Move down");
        down.getAccessibleContext().setAccessibleName("Move cell " + (index + 1) + " down");
        down.setEnabled(canWrite() && cell.isEditable() && index + 1 < notebook.cells().size());
        down.addActionListener(event -> {
            if (edit("Move notebook cell", model -> model.moveCell(cell.id(), model.indexOf(cell.id()) + 1), true)) focusCell(cell.id());
        });
        extra.add(down);
        var delete = cellButton("Delete", "Delete cell");
        delete.getAccessibleContext().setAccessibleName("Delete cell " + (index + 1));
        delete.setEnabled(canWrite() && cell.isDeletable());
        delete.addActionListener(event -> edit("Delete notebook cell", model -> model.removeCell(cell.id()), true));
        extra.add(delete);
        if (cell.type() == CellType.CODE) {
            var run = new JButton("Run cell");
            run.getAccessibleContext().setAccessibleName("Run cell " + (index + 1));
            runButtons.put(cell.id(), run);
            run.setEnabled(canWrite() && execution != null && execution.canQueueCells());
            run.setToolTipText("Run this code cell (Shift+Enter)");
            run.addActionListener(event -> {
                if (runButtons.get(cell.id()) != run || !runnable(run)) return;
                execution.run(cell.id());
            });
            controls.add(run, 0);
            var clear = cellButton("Clear", "Clear outputs");
            clear.getAccessibleContext().setAccessibleName("Clear cell " + (index + 1) + " outputs");
            clear.setEnabled(canWrite() && (!cell.outputs().isEmpty() || cell.executionCount() != null));
            clear.addActionListener(event -> {
                if (edit("Clear notebook outputs", model -> model.clearOutputs(cell.id()), true)) focusCell(cell.id());
            });
            extra.add(clear);
        }
        for (var item : extra) {
            item.setVisible(false);
            controls.add(item);
        }
        more.addActionListener(event -> {
            boolean expand = !extra.getFirst().isVisible();
            for (var item : extra) item.setVisible(expand);
            more.setText(expand ? "Less" : "More");
            more.setToolTipText(expand ? "Hide additional cell actions" : "Show move, delete and output actions for this cell");
            controls.revalidate();
            controls.repaint();
        });
        return controls;
    }

    private static JButton cellButton(String text, String tooltip) {
        var button = new JButton(text);
        button.setToolTipText(tooltip);
        return button;
    }

    private boolean runnable(JButton button) {
        return selected && !dirty && !disposed && !project.isDisposed() && canWrite() && button.isEnabled() && execution.canQueueCells()
                && renderedStamp == document.getModificationStamp();
    }

    private boolean edit(String title, Consumer<NotebookDocument> operation, boolean redraw) {
        if (disposed || notebook == null || document == null) return false;
        try {
            committing = true;
            notebook = NotebookEdits.commit(project, file, document, notebook, renderedStamp, title, operation);
            renderedStamp = document.getModificationStamp();
            generation++;
            dirty = false;
            status.setText("Notebook updated. Ctrl+S saves; Undo/Redo uses the shared JSON document.");
            if (!applyingExecution && execution != null) execution.documentEdited();
            if (redraw) render();
            return true;
        } catch (NotebookFormatException | IllegalArgumentException | IllegalStateException rejected) {
            dirty = true;
            long expected = ++generation;
            String message = rejected.getMessage();
            status.setText(message);
            ApplicationManager.getApplication().invokeLater(() -> {
                if (!disposed && !project.isDisposed() && generation == expected) {
                    reload();
                    status.setText(message);
                }
            });
            return false;
        } finally { committing = false; }
    }

    boolean hasOwnedKernelProcesses() { return execution != null && execution.hasOwnedProcesses(); }

    private void focusCell(String id) {
        int targetPage = notebook.indexOf(id) / PAGE_SIZE * PAGE_SIZE;
        if (targetPage != pageStart) {
            pageStart = targetPage;
            render();
        }
        focus.select(id);
    }

    private void clearSourceEditors() {
        for (Disposable lifetime : sourceLifetimes) Disposer.dispose(lifetime);
        sourceLifetimes.clear();
        cellEditors.clear();
        markdownPreviews.clear();
        outputHosts.clear();
        renderedOutputs.values().forEach(RenderedOutput::release);
        renderedOutputs.clear();
        codePanels.clear();
        runButtons.clear();
        for (Editor editor : sourceEditors) EditorFactory.getInstance().releaseEditor(editor);
        sourceEditors.clear();
    }

    @Override public @NotNull JComponent getComponent() { return component; }
    @Override public JComponent getPreferredFocusedComponent() {
        return focus.preferred(cells);
    }
    @Override public @NotNull String getName() { return "Notebook"; }
    @Override public void setState(@NotNull FileEditorState state) {}
    @Override public boolean isModified() { return document != null && FileDocumentManager.getInstance().isDocumentUnsaved(document); }
    @Override public boolean isValid() { return !disposed && file.isValid(); }
    @Override public VirtualFile getFile() { return file; }
    @Override public Document @NotNull [] getDocuments() { return document == null ? new Document[0] : new Document[]{document}; }
    @Override public void selectNotify() { selected = true; runtime.refreshSelection(); if (dirty) reload(); }
    @Override public void deselectNotify() { focus.capture(); selected = false; }
    @Override public void addPropertyChangeListener(@NotNull PropertyChangeListener listener) { changes.addPropertyChangeListener(listener); }
    @Override public void removePropertyChangeListener(@NotNull PropertyChangeListener listener) { changes.removePropertyChangeListener(listener); }
    @Override public void dispose() {
        disposed = true;
        generation++;
        clearSourceEditors();
        changes.firePropertyChange(FileEditor.getPropValid(), true, false);
    }
}
