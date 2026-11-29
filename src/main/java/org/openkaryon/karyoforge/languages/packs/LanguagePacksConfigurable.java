package org.openkaryon.karyoforge.languages.packs;

import com.google.gson.Gson;
import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.options.ConfigurationException;
import com.intellij.openapi.options.SearchableConfigurable;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import com.redhat.devtools.lsp4ij.LanguageServerManager;
import org.jetbrains.annotations.NotNull;

import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JPanel;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;

public final class LanguagePacksConfigurable implements SearchableConfigurable {
    private final LanguagePack[] offered;
    public LanguagePacksConfigurable() { this(false); }
    public LanguagePacksConfigurable(boolean recommendedOnly) {
        var request = org.openkaryon.karyoforge.usage.UsageCapabilities.request(null, java.util.Set.of(), java.util.Set.of(), java.util.Set.of());
        var selection = request.effectiveSelection();
        boolean all = !recommendedOnly || Boolean.TRUE.equals(selection.overrides().get("language-servers"));
        offered = java.util.Arrays.stream(LanguagePack.values()).filter(pack -> all || selection.languages().contains(pack.key())
                || selection.modules().contains("bioinformatics") && (pack == LanguagePack.WDL || pack == LanguagePack.CWL)).toArray(LanguagePack[]::new);
    }
    private static final Gson JSON = new Gson();
    private final Map<LanguagePack, Draft> drafts = new EnumMap<>(LanguagePack.class);

    private JComboBox<LanguagePack> selector;
    private LanguagePack current;
    private JBCheckBox enabled;
    private TextFieldWithBrowseButton executable;
    private JBTextArea arguments;
    private JBTextArea environment;
    private JBTextArea initialization;
    private JBTextArea settings;
    private JBTextField serverRoot;
    private JBLabel hint;

    @Override public @NotNull String getId() { return "org.openkaryon.karyoforge.settings.languageServers"; }
    @Override public String getDisplayName() { return "Language Servers"; }

    @Override
    public JComponent createComponent() {
        selector = new JComboBox<>(offered);
        enabled = new JBCheckBox("Enable this language server");
        executable = new TextFieldWithBrowseButton();
        executable.getTextField().getAccessibleContext().setAccessibleName("Language server executable");
        executable.addBrowseFolderListener(null, FileChooserDescriptorFactory.singleFile()
                .withTitle("Select Installed Language Server"));
        hint = new JBLabel();
        arguments = textArea("Arguments");
        environment = textArea("Environment overrides");
        initialization = textArea("Initialization options");
        settings = textArea("Server settings");
        serverRoot = new JBTextField();
        serverRoot.getAccessibleContext().setAccessibleName("Server workspace root");
        serverRoot.getEmptyText().setText("Optional POSIX path, such as /workspace");

        var form = FormBuilder.createFormBuilder()
                .addLabeledComponent("Language", selector)
                .addComponent(enabled)
                .addLabeledComponent("Executable", executable)
                .addComponent(hint)
                .addLabeledComponent("Server workspace root", serverRoot)
                .addLabeledComponent("Arguments (one per line)", new JBScrollPane(arguments), 0, true)
                .addLabeledComponent("Environment overrides (JSON string values)", new JBScrollPane(environment), 0, true)
                .addLabeledComponent("Initialization options (JSON object)", new JBScrollPane(initialization), 0, true)
                .addLabeledComponent("Server settings (JSON object)", new JBScrollPane(settings), 0, true)
                .addComponentFillVertically(new JPanel(), 0)
                .getPanel();
        selector.addActionListener(event -> {
            captureFields();
            show((LanguagePack) selector.getSelectedItem());
        });
        reset();
        return new JBScrollPane(form);
    }

    private static JBTextArea textArea(String accessibleName) {
        var area = new JBTextArea(3, 45);
        area.getAccessibleContext().setAccessibleName(accessibleName);
        return area;
    }

    private void captureFields() {
        if (current == null) return;
        drafts.put(current, new Draft(enabled.isSelected(), executable.getText().strip(), arguments.getText(),
                environment.getText().strip(), initialization.getText().strip(), settings.getText().strip(), serverRoot.getText().strip()));
    }

    private void show(LanguagePack pack) {
        current = pack;
        if (pack == null) return;
        Draft draft = drafts.get(pack);
        enabled.setSelected(draft.enabled());
        executable.setText(draft.executable());
        arguments.setText(draft.arguments());
        environment.setText(draft.environment());
        initialization.setText(draft.initialization());
        settings.setText(draft.settings());
        serverRoot.setText(draft.serverRoot());
        hint.setText(pack.executableHint());
    }

    @Override
    public boolean isModified() {
        captureFields();
        var stored = LanguagePackSettings.getInstance();
        for (var entry : drafts.entrySet()) {
            try {
                if (!entry.getValue().profile().equals(stored.profile(entry.getKey()))) return true;
            } catch (IllegalArgumentException invalid) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void apply() throws ConfigurationException {
        captureFields();
        var stored = LanguagePackSettings.getInstance();
        Map<LanguagePack, LanguagePackSettings.Profile> changed = new EnumMap<>(LanguagePack.class);
        for (var entry : drafts.entrySet()) {
            var pack = entry.getKey();
            try {
                var profile = entry.getValue().profile();
                if (profile.equals(stored.profile(pack))) continue;
                profile.validate();
                changed.put(pack, profile);
            } catch (IllegalArgumentException invalid) {
                throw new ConfigurationException(pack + " — " + invalid.getMessage());
            }
        }
        changed.forEach(LanguagePacksConfigurable::applyProfile);
    }

    public static void applyProfile(LanguagePack pack, LanguagePackSettings.Profile profile) {
        profile.validate();
        LanguagePackSettings.getInstance().setProfile(pack, profile);
        for (var project : ProjectManager.getInstance().getOpenProjects()) {
            if (project.isDisposed()) continue;
            var manager = LanguageServerManager.getInstance(project);
            if (!profile.isConfigured()) {
                manager.stop(pack.serverId(), new LanguageServerManager.StopOptions().setWillDisable(false));
            } else if (TrustedProjects.isProjectTrusted(project)
                    && Arrays.stream(FileEditorManager.getInstance(project).getOpenFiles()).anyMatch(pack::accepts)) {
                manager.start(pack.serverId(), new LanguageServerManager.StartOptions().setForceRestart(true));
            }
        }
    }

    @Override
    public void reset() {
        if (selector == null) return;
        var stored = LanguagePackSettings.getInstance();
        drafts.clear();
        for (var pack : offered) {
            var profile = stored.profile(pack);
            drafts.put(pack, new Draft(profile.enabled, profile.executable, String.join("\n", profile.arguments),
                    profile.environment.isEmpty() ? "" : JSON.toJson(profile.environment),
                    profile.initializationOptions, profile.serverSettings, profile.serverWorkspaceRoot));
        }
        show((LanguagePack) selector.getSelectedItem());
    }

    @Override
    public void disposeUIResources() {
        if (executable != null) executable.dispose();
        selector = null;
        current = null;
        enabled = null;
        executable = null;
        arguments = null;
        environment = null;
        initialization = null;
        settings = null;
        serverRoot = null;
        hint = null;
        drafts.clear();
    }

    private record Draft(boolean enabled, String executable, String arguments, String environment,
                         String initialization, String settings, String serverRoot) {
        LanguagePackSettings.Profile profile() {
            var profile = new LanguagePackSettings.Profile();
            profile.enabled = enabled;
            profile.executable = executable;
            if (!arguments.isEmpty()) profile.arguments.addAll(Arrays.asList(arguments.split("\\R", -1)));
            profile.environment.putAll(LanguagePackSettings.parseEnvironment(environment));
            profile.initializationOptions = initialization;
            profile.serverSettings = settings;
            profile.serverWorkspaceRoot = serverRoot;
            return profile;
        }
    }
}
