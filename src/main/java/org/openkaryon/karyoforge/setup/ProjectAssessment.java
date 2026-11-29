package org.openkaryon.karyoforge.setup;

import com.intellij.execution.RunManager;
import com.intellij.ide.plugins.PluginManagerCore;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.extensions.PluginId;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.projectRoots.Sdk;
import com.intellij.openapi.roots.ModuleRootManager;
import org.openkaryon.karyoforge.languages.nextflow.NextflowServerSettings;
import org.openkaryon.karyoforge.languages.packs.LanguagePack;
import org.openkaryon.karyoforge.languages.packs.LanguagePackSettings;
import org.openkaryon.karyoforge.languages.python.PythonInterpreters;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Read-only evidence and existing native state. Explicit assessment may probe Python; passive offers do not. */
public final class ProjectAssessment {
    public enum State { READY, ACTIONABLE, MANUAL, INFO }
    public record ModuleState(Module module, Sdk sdk, boolean inherited) {
        public ModuleState(Module module, Sdk sdk) { this(module, sdk, ModuleRootManager.getInstance(module).isSdkInherited()); }
    }
    public record Server(String executable, List<String> arguments) { public Server { arguments = List.copyOf(arguments); } }
    static final Map<LanguagePack, Server> SERVERS = Map.of(
            LanguagePack.GO, new Server("gopls", List.of("serve")),
            LanguagePack.RUST, new Server("rust-analyzer", List.of()),
            LanguagePack.C_CPP, new Server("clangd", List.of()),
            LanguagePack.CSHARP, new Server("csharp-ls", List.of()),
            LanguagePack.FORTRAN, new Server("fortls", List.of()),
            LanguagePack.HASKELL, new Server("haskell-language-server-wrapper", List.of("--lsp")),
            LanguagePack.JULIA, new Server("julia", List.of("--startup-file=no", "--history-file=no", "-e", "using LanguageServer; runserver()")),
            LanguagePack.WDL, new Server("sprocket", List.of("analyzer", "--stdio")),
            LanguagePack.CWL, new Server("benten-ls", List.of()));
    public record Item(ProjectKind kind, ProjectScan.Match evidence, State state, String status,
                       List<SetupPython.Candidate> interpreters, List<ModuleState> modules,
                       List<Path> executables, List<String> arguments, List<Path> javas,
                       List<SetupRunTemplates.Template> runs, LanguagePackSettings.Profile profile, String nextflowCommand) {
        public Item {
            interpreters = List.copyOf(interpreters); modules = List.copyOf(modules); executables = List.copyOf(executables);
            arguments = List.copyOf(arguments); javas = List.copyOf(javas); runs = List.copyOf(runs);
            profile = profile == null ? null : profile.copy();
        }
        @Override public LanguagePackSettings.Profile profile() { return profile == null ? null : profile.copy(); }
        public boolean worthOffering() { return state == State.ACTIONABLE || kind == ProjectKind.PYTHON && state == State.MANUAL || !runs.isEmpty(); }
    }
    public record Result(List<Item> items, ProjectScan.Result scan) {
        public Result { items = List.copyOf(items); }
        public boolean worthOffering() { return items.stream().anyMatch(Item::worthOffering); }
    }
    private ProjectAssessment() {}

    public static Result read(Project project, Path root, SetupTools tools, boolean probePython, Runnable check) throws IOException {
        return read(project, root, tools, probePython, kind -> true, check);
    }
    public static Result read(Project project, Path root, SetupTools tools, boolean probePython,
                              java.util.function.Predicate<ProjectKind> include, Runnable check) throws IOException {
        var scan = ProjectScan.read(root, ProjectScan.DEFAULT_BOUNDS, check); var items = new ArrayList<Item>();
        List<SetupPython.Candidate> interpreters = null;
        for (var entry : scan.matches().entrySet()) {
            check.run(); if (project.isDisposed()) throw new IOException("The project closed during assessment.");
            ProjectKind kind = entry.getKey(); if (!include.test(kind)) continue;
            var evidence = entry.getValue();
            if ((kind == ProjectKind.PYTHON || kind == ProjectKind.JUPYTER) && interpreters == null) {
                var roots = new ArrayList<>(SetupPython.roots(project)); if (!roots.contains(root)) roots.add(root);
                interpreters = probePython ? SetupPython.discover(roots, tools, check) : SetupPython.quick(roots, tools, check);
            }
            items.add(switch (kind) {
                case PYTHON -> python(project, evidence, interpreters);
                case JUPYTER -> item(kind, evidence, State.INFO,
                        interpreters.stream().anyMatch(c -> c.probe() != null && c.probe().jupyterReady())
                                ? "A discovered interpreter has ipykernel and jupyter_client. Choose its kernel in the notebook toolbar."
                                : "Choose a kernel in the notebook toolbar. Local execution requires ipykernel and jupyter_client in the selected environment.",
                        interpreters, List.of(), List.of(), List.of(), List.of(), List.of(), null, "");
                case R -> {
                    var found = new LinkedHashSet<>(tools.find("Rscript", List.of()));
                    if (tools.windows()) for (Path bin : SetupTools.versioned(Path.of(tools.or("ProgramFiles", "C:/Program Files"), "R"), "R-", "bin"))
                        for (String file : List.of("x64/Rscript.exe", "Rscript.exe")) if (Files.isRegularFile(bin.resolve(file))) { found.add(bin.resolve(file)); break; }
                    yield item(kind, evidence, State.INFO, (found.isEmpty() ? "Choose or install an R runtime to run scripts." : "Rscript found: " + found.iterator().next() + ".")
                            + " Editing uses the optional R Language plugin; execution uses the KaryoForge R script configuration.",
                            List.of(), List.of(), List.copyOf(found), List.of(), List.of(), List.of(), null, "");
                }
                case SNAKEMAKE -> item(kind, evidence, pluginEnabled("SnakeCharm") ? State.READY : State.INFO,
                        pluginEnabled("SnakeCharm") ? "SnakeCharm editing is enabled. Run explicitly with a Snakemake configuration."
                                : "Enable or install SnakeCharm in Plugins for Snakemake editing. Workflows use the Snakemake run configuration.",
                        List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null, "");
                case NEXTFLOW -> {
                    String command = NextflowServerSettings.getInstance().command(); boolean support = SetupLanguageSupport.current() != null;
                    yield item(kind, evidence, !command.isBlank() && support ? State.READY : State.MANUAL,
                            !support ? "Nextflow highlighting is available. Enable LSP4IJ for language-server setup."
                                    : command.isBlank() ? "Highlighting is available. Choose an existing Java runtime and Nextflow language-server JAR for navigation and diagnostics."
                                    : "Configured Nextflow language server: " + command,
                            List.of(), List.of(), List.of(), List.of(), tools.javaRuntimes(), List.of(), null, command);
                }
                default -> pack(project, root, kind, evidence, tools);
            });
        }
        check.run(); return new Result(items, scan);
    }
    private static Item python(Project project, ProjectScan.Match evidence, List<SetupPython.Candidate> candidates) {
        var modules = ReadAction.compute(() -> {
            var result = new ArrayList<ModuleState>();
            for (Module module : ModuleManager.getInstance(project).getModules()) if (!module.isDisposed() && PythonInterpreters.status(module) != PythonInterpreters.Status.READY)
                result.add(new ModuleState(module, ModuleRootManager.getInstance(module).getSdk()));
            return result;
        });
        boolean anyModules = ReadAction.compute(() -> ModuleManager.getInstance(project).getModules().length > 0);
        State state = !anyModules ? State.MANUAL : modules.isEmpty() ? State.READY : candidates.isEmpty() ? State.MANUAL : State.ACTIONABLE;
        String status = !anyModules ? "This project has no module to assign an interpreter to."
                : modules.isEmpty() ? "The project modules already have ready Python interpreters."
                : "Choose an existing Python interpreter for the selected modules. Existing ready interpreters are preserved.";
        return item(ProjectKind.PYTHON, evidence, state, status, candidates, modules, List.of(), List.of(), List.of(), List.of(), null, "");
    }
    private static Item pack(Project project, Path root, ProjectKind kind, ProjectScan.Match evidence, SetupTools tools) {
        LanguagePack pack = kind.pack(); var profile = LanguagePackSettings.getInstance().profile(pack);
        var found = new LinkedHashSet<Path>(); Server defaults = SERVERS.get(pack); List<String> args = defaults == null ? List.of() : defaults.arguments();
        boolean exists = false;
        try { exists = !profile.executable.isBlank() && Path.of(profile.executable).isAbsolute() && Files.isRegularFile(Path.of(profile.executable)); }
        catch (java.nio.file.InvalidPathException invalid) { }
        if (exists) { found.add(Path.of(profile.executable)); args = List.copyOf(profile.arguments); }
        if (defaults != null) found.addAll(tools.find(defaults.executable(), tools.serverDirectories(defaults.executable())));
        boolean support = SetupLanguageSupport.current() != null;
        State state = exists && profile.enabled && support ? State.READY : !found.isEmpty() && support ? State.ACTIONABLE : State.MANUAL;
        String status = !support ? "Highlighting remains available. Enable LSP4IJ to configure language servers."
                : state == State.READY ? "Language server configured and enabled: " + profile.executable
                : !found.isEmpty() ? "Enable a selected installed server for navigation and diagnostics."
                : pack.executableHint();
        var runs = SetupRunTemplates.forKind(kind, root, tools).stream()
                .filter(template -> ReadAction.compute(() -> RunManager.getInstance(project).findConfigurationByName(template.name()) == null)).toList();
        return item(kind, evidence, state, status, List.of(), List.of(), List.copyOf(found), args, List.of(), runs, profile, "");
    }
    static boolean pluginEnabled(String name) {
        var id = PluginId.getId(name);
        for (var plugin : PluginManagerCore.getLoadedPlugins()) if (id.equals(plugin.getPluginId())) return true;
        return false;
    }
    private static Item item(ProjectKind kind, ProjectScan.Match evidence, State state, String status,
                             List<SetupPython.Candidate> python, List<ModuleState> modules, List<Path> executables,
                             List<String> args, List<Path> javas, List<SetupRunTemplates.Template> runs,
                             LanguagePackSettings.Profile profile, String nextflow) {
        return new Item(kind, evidence, state, status, python, modules, executables, args, javas, runs, profile, nextflow);
    }
}
