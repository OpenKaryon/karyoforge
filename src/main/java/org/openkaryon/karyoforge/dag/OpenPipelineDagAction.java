package org.openkaryon.karyoforge.dag;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindowAnchor;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.content.ContentFactory;
import kotlin.Unit;
import org.jetbrains.annotations.NotNull;

import javax.swing.JButton;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.io.IOException;

public final class OpenPipelineDagAction extends DumbAwareAction {
    private static final String WINDOW_ID = "KaryoForge DAG";
    private static final Key<Object> LOAD = Key.create("org.openkaryon.karyoforge.dag.latestLoad");

    @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.BGT; }

    @Override public void update(@NotNull AnActionEvent event) {
        event.getPresentation().setEnabledAndVisible(event.getProject() != null);
    }

    @Override public void actionPerformed(@NotNull AnActionEvent event) {
        var project = event.getProject();
        if (project == null) return;
        var descriptor = FileChooserDescriptorFactory.singleFile()
                .withExtensionFilter("Graphviz DOT", "dot")
                .withFileFilter(VirtualFile::isInLocalFileSystem)
                .withTitle("Open Pipeline DAG");
        FileChooser.chooseFile(descriptor, project, null, file -> open(project, file));
    }

    static void open(Project project, VirtualFile file) {
        var request = new Object();
        project.putUserData(LOAD, request);
        new Task.Backgroundable(project, "Reading Pipeline DAG", true) {
            private PipelineGraph graph;
            private PipelineLayout layout;

            @Override public void run(@NotNull ProgressIndicator indicator) {
                if (!file.isInLocalFileSystem() || file.isDirectory() || !"dot".equalsIgnoreCase(file.getExtension())) {
                    throw new IllegalArgumentException("Choose a local DOT file.");
                }
                if (file.getLength() > DotPipelineReader.MAX_BYTES) {
                    throw new IllegalArgumentException("The DOT file exceeds 4,000,000 bytes.");
                }
                try (var stream = file.getInputStream()) {
                    graph = DotPipelineReader.read(stream, indicator::checkCanceled);
                    layout = new PipelineLayout(graph, indicator::checkCanceled);
                } catch (IOException unreadable) {
                    throw new IllegalArgumentException("Could not read the selected DOT file.");
                }
            }

            @Override public void onSuccess() {
                if (!isCurrent()) return;
                var windows = ToolWindowManager.getInstance(project);
                var window = windows.getToolWindow(WINDOW_ID);
                if (window == null) {
                    window = windows.registerToolWindow(WINDOW_ID, builder -> {
                        builder.anchor = ToolWindowAnchor.RIGHT;
                        builder.shouldBeAvailable = true;
                        return Unit.INSTANCE;
                    });
                }
                var contents = window.getContentManager();
                contents.removeAllContents(true);
                contents.addContent(ContentFactory.getInstance().createContent(view(graph, layout), file.getName(), false));
                window.activate(null);
            }

            @Override public void onThrowable(@NotNull Throwable error) {
                if (isCurrent()) {
                    String message = error instanceof IllegalArgumentException ? error.getMessage() : "Could not open the DOT graph.";
                    Messages.showErrorDialog(project, message, "Cannot Open Pipeline DAG");
                }
            }

            private boolean isCurrent() { return !project.isDisposed() && project.getUserData(LOAD) == request; }
        }.queue();
    }

    private static JPanel view(PipelineGraph graph, PipelineLayout layout) {
        var canvas = new PipelineCanvas(graph, layout);
        canvas.getAccessibleContext().setAccessibleName("Pipeline graph");
        var toolbar = new JPanel(new FlowLayout(FlowLayout.LEADING));
        var out = new JButton("Zoom Out");
        var in = new JButton("Zoom In");
        var reset = new JButton("Actual Size");
        out.addActionListener(event -> canvas.setZoom(canvas.zoom() / 1.25));
        in.addActionListener(event -> canvas.setZoom(canvas.zoom() * 1.25));
        reset.addActionListener(event -> canvas.setZoom(1));
        toolbar.add(out);
        toolbar.add(in);
        toolbar.add(reset);
        toolbar.add(new JBLabel(graph.nodes().size() + " nodes, " + graph.edges().size() + " edges"));
        var panel = new JPanel(new BorderLayout());
        panel.add(toolbar, BorderLayout.NORTH);
        panel.add(new JBScrollPane(canvas), BorderLayout.CENTER);
        return panel;
    }
}
