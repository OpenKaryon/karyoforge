package org.openkaryon.karyoforge.setup;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.ui.EditorNotifications;
import com.intellij.util.execution.ParametersListUtil;
import org.openkaryon.karyoforge.languages.nextflow.NextflowServerSettings;
import org.openkaryon.karyoforge.languages.packs.LanguagePack;
import org.openkaryon.karyoforge.languages.packs.LanguagePackSettings;
import org.openkaryon.karyoforge.languages.python.ExistingPythonEnvironments;
import org.openkaryon.karyoforge.languages.python.PythonInterpreters;
import org.openkaryon.karyoforge.run.ShellRunConfiguration;
import org.openkaryon.karyoforge.run.ShellRunType;
import org.openkaryon.karyoforge.settings.ProjectRunStorage;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Applies only explicit choices, after validating the whole selection against current native state. */
public final class ProjectSetupApplier {
    private ProjectSetupApplier() {}
    public sealed interface Choice permits PythonChoice, ServerChoice, NextflowChoice, RunChoice {}
    public record PythonChoice(Path executable, List<ProjectAssessment.ModuleState> modules) implements Choice {
        public PythonChoice { modules = List.copyOf(modules); }
    }
    public record ServerChoice(LanguagePack pack, Path executable, List<String> arguments, LanguagePackSettings.Profile expected) implements Choice {
        public ServerChoice { arguments = List.copyOf(arguments); expected = expected.copy(); }
        @Override public LanguagePackSettings.Profile expected() { return expected.copy(); }
    }
    public record NextflowChoice(Path java, Path jar, String expected) implements Choice {}
    public record RunChoice(String name, Path executable, List<String> arguments) implements Choice {
        public RunChoice { arguments = List.copyOf(arguments); }
    }
    public static List<String> apply(Project project, List<Choice> choices) {
        ApplicationManager.getApplication().assertIsDispatchThread();
        choices = List.copyOf(choices);
        validate(project, choices);
        var prepared = new LinkedHashMap<PythonChoice, com.intellij.openapi.projectRoots.Sdk>();
        for (Choice choice : choices) if (choice instanceof PythonChoice python) {
            var sdk = ExistingPythonEnvironments.prepare(python.executable());
            if (sdk == null) throw new IllegalArgumentException("The selected Python interpreter could not be initialized.");
            prepared.put(python, sdk);
        }
        // Native SDK setup may pump UI events. Recheck every draft before adopting any choice.
        validate(project, choices);
        var applied = new ArrayList<String>();
        for (Choice choice : choices) {
            if (choice instanceof PythonChoice python) {
                for (var state : python.modules()) PythonInterpreters.assign(state.module(), prepared.get(python));
                applied.add("Python: " + python.executable());
            } else if (choice instanceof ServerChoice server) {
                var profile = server.expected(); profile.enabled = true; profile.executable = server.executable().toString(); profile.arguments = new ArrayList<>(server.arguments());
                Objects.requireNonNull(SetupLanguageSupport.current()).apply(server.pack(), profile); applied.add("Language server: " + server.pack());
            } else if (choice instanceof NextflowChoice nextflow) {
                Objects.requireNonNull(SetupLanguageSupport.current()).applyNextflow(nextflowCommand(nextflow)); applied.add("Nextflow language server");
            } else if (choice instanceof RunChoice run && createRun(project, run)) applied.add("Run configuration: " + run.name());
        }
        if (!project.isDisposed()) EditorNotifications.getInstance(project).updateAllNotifications();
        return List.copyOf(applied);
    }
    static String nextflowCommand(NextflowChoice choice) {
        return ParametersListUtil.join(List.of(choice.java().toString(), "-Xmx512m", "-jar", choice.jar().toString()));
    }
    static void validate(Project project, List<Choice> choices) {
        if (project.isDisposed()) throw new IllegalArgumentException("The project closed. Reopen project setup.");
        var owners = new HashSet<String>(); var modules = new HashSet<com.intellij.openapi.module.Module>();
        for (Choice choice : choices) {
            if (choice instanceof PythonChoice python) {
                requireFile(python.executable(), "Python interpreter");
                if (python.modules().isEmpty()) throw new IllegalArgumentException("Select at least one module needing a Python interpreter.");
                for (var state : python.modules()) {
                    var module = state.module();
                    if (module.isDisposed() || module.getProject() != project || !modules.add(module)
                            || ModuleRootManager.getInstance(module).getSdk() != state.sdk()
                            || ModuleRootManager.getInstance(module).isSdkInherited() != state.inherited()
                            || PythonInterpreters.status(module) == PythonInterpreters.Status.READY
                            && ExistingPythonEnvironments.registered(python.executable()) != com.jetbrains.python.sdk.PythonSdkUtil.findPythonSdk(module))
                        throw new IllegalArgumentException("Module interpreter choices changed. Reopen project setup.");
                }
            } else if (choice instanceof ServerChoice server) {
                requireSupport(); requireFile(server.executable(), "language server");
                if (!owners.add(server.pack().key()) || !server.expected().equals(LanguagePackSettings.getInstance().profile(server.pack())))
                    throw new IllegalArgumentException("Language-server settings changed. Reopen project setup.");
                var profile = server.expected(); profile.enabled = true; profile.executable = server.executable().toString(); profile.arguments = new ArrayList<>(server.arguments()); profile.validate();
            } else if (choice instanceof NextflowChoice nextflow) {
                requireSupport(); requireFile(nextflow.java(), "Java runtime"); requireFile(nextflow.jar(), "Nextflow language-server JAR");
                if (!nextflow.jar().getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) throw new IllegalArgumentException("Choose a Nextflow language-server .jar file.");
                if (!owners.add("nextflow") || !nextflow.expected().equals(NextflowServerSettings.getInstance().command())) throw new IllegalArgumentException("Nextflow settings changed. Reopen project setup.");
            } else if (choice instanceof RunChoice run) {
                requireFile(run.executable(), "run tool");
                if (run.name().isBlank() || !owners.add("run:" + run.name()) || run.arguments().isEmpty() || run.arguments().stream().anyMatch(arg -> arg == null || arg.indexOf('\0') >= 0))
                    throw new IllegalArgumentException("Choose a named run template with literal arguments.");
            }
        }
    }
    private static void requireSupport() { if (SetupLanguageSupport.current() == null) throw new IllegalArgumentException("Enable LSP4IJ before applying language-server choices."); }
    private static void requireFile(Path file, String description) {
        if (file == null || !file.isAbsolute() || !Files.isRegularFile(file)) throw new IllegalArgumentException("Choose an existing " + description + ": " + file + " was not found.");
    }
    private static boolean createRun(Project project, RunChoice choice) {
        var manager = RunManager.getInstance(project); if (manager.findConfigurationByName(choice.name()) != null) return false;
        project.getService(ProjectRunStorage.class);
        var type = ConfigurationTypeUtil.findConfigurationType(ShellRunType.class);
        var settings = manager.createConfiguration(choice.name(), type.getConfigurationFactories()[0]);
        var options = ((ShellRunConfiguration) settings.getConfiguration()).getOptions();
        options.setCommand(ParametersListUtil.join(List.of(choice.executable().toString()))); options.setScript("");
        options.setArguments(ParametersListUtil.join(choice.arguments())); options.setWorkingDirectory("$PROJECT_DIR$");
        manager.addConfiguration(settings); manager.setSelectedConfiguration(settings); return true;
    }
}
