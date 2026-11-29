package org.openkaryon.karyoforge.usage;

import java.util.Set;

/** Stable workflow vocabulary; no entry installs or starts its provider. */
public final class UsageCatalog {
    private UsageCatalog() {}

    public interface Entry { String id(); String label(); }

    public enum Capability implements Entry {
        COMMON_FILES("common-files", "Common file editors and previews"),
        FILE_EXECUTION("file-execution", "Explicit notebook and file execution"),
        GENOMIC_FILE_CONTROLS("genomic-file-controls", "File-local sequence and variant controls"),
        PRESET_SETTINGS("preset-settings", "Presets and modules"),
        PROJECT_SETUP("project-setup", "Project setup"),
        NOTEBOOK_WORKFLOWS("notebook-workflows", "Notebook workflows"),
        BUILD_WORKFLOWS("build-workflows", "Build, run and test workflows"),
        PYTHON_SETUP("python-setup", "Python setup"),
        R_SETUP("r-setup", "R setup"),
        NEXTFLOW_SETUP("nextflow-setup", "Nextflow setup"),
        SNAKEMAKE_SETUP("snakemake-setup", "Snakemake setup"),
        LANGUAGE_SERVERS("language-servers", "Language server setup"),
        JVM_SETUP("jvm-setup", "JVM project setup"),
        WEB_SETUP("web-setup", "Web and frontend provider guidance"),
        STUDIES("studies", "Study scaffolds"),
        DATABASES("databases", "Databases"),
        REMOTE_HPC("remote-hpc", "Remote and HPC execution"),
        CONTAINERS("containers", "Container execution targets"),
        PIPELINE_GRAPH("pipeline-graph", "Pipeline graph inspection");

        private final String id, label;
        Capability(String id, String label) { this.id = id; this.label = label; }
        public String id() { return id; }
        public String label() { return label; }
    }

    public enum Role implements Entry {
        EVERYDAY("everyday", "General editing"),
        DEVELOPMENT("development", "Software Development", Capability.BUILD_WORKFLOWS),
        SCIENCE_DATA("science-data", "Science & data", Capability.NOTEBOOK_WORKFLOWS),
        ML_AI("ml-ai", "ML & AI", Capability.NOTEBOOK_WORKFLOWS);

        private final String id, label;
        private final Set<Capability> recommendations;
        Role(String id, String label, Capability... recommendations) {
            this.id = id; this.label = label; this.recommendations = Set.of(recommendations);
        }
        public String id() { return id; }
        public String label() { return label; }
        public Set<Capability> recommendations() { return recommendations; }
    }

    public enum Module implements Entry {
        BIOINFORMATICS("bioinformatics", "Bioinformatics", Capability.STUDIES,
                Capability.NEXTFLOW_SETUP, Capability.SNAKEMAKE_SETUP, Capability.LANGUAGE_SERVERS),
        DATABASES("databases", "Databases", Capability.DATABASES),
        REMOTE_HPC("remote-hpc", "Remote / HPC", Capability.REMOTE_HPC),
        CONTAINERS("containers", "Containers / execution targets", Capability.CONTAINERS);

        private final String id, label;
        private final Set<Capability> capabilities;
        Module(String id, String label, Capability... capabilities) {
            this.id = id; this.label = label; this.capabilities = Set.of(capabilities);
        }
        public String id() { return id; }
        public String label() { return label; }
        public Set<Capability> capabilities() { return capabilities; }
    }

    public enum Focus implements Entry {
        PYTHON("python", "Python", Capability.PYTHON_SETUP,
                "Python Community editing, tests and debugging; an installed interpreter is selected separately."),
        JVM("jvm", "JVM", Capability.JVM_SETUP,
                "Use the installed platform's supported JVM providers and explicit build import."),
        WEB("web", "Web / frontend", Capability.WEB_SETUP,
                "Installed text, grammar and language-server providers only; full native frontend tooling is not bundled."),
        R("r", "R", Capability.R_SETUP,
                "R execution requires an installed runtime; native R editing requires the optional R Language plugin."),
        NEXTFLOW("nextflow", "Nextflow", Capability.NEXTFLOW_SETUP,
                "Built-in grammar and explicit execution; language-server setup requires LSP4IJ, Java and an existing server JAR."),
        SNAKEMAKE("snakemake", "Snakemake", Capability.SNAKEMAKE_SETUP,
                "Explicit Snakemake execution; enhanced editing requires the optional SnakeCharm plugin."),
        GO("go", "Go"), RUST("rust", "Rust"), C_CPP("c-cpp", "C / C++"),
        CSHARP("csharp", "C#"), PHP("php", "PHP"), FORTRAN("fortran", "Fortran"),
        WDL("wdl", "WDL"), CWL("cwl", "CWL"), HASKELL("haskell", "Haskell"),
        JULIA("julia", "Julia"), M68K("m68k", "Motorola 68k"), MAKEFILE("makefile", "Makefile");

        private final String id, label, providerHint;
        private final Capability capability;
        Focus(String id, String label) {
            this(id, label, Capability.LANGUAGE_SERVERS,
                    "Grammar support and optional LSP4IJ integration; select an installed matching language server separately.");
        }
        Focus(String id, String label, Capability capability, String providerHint) {
            this.id = id; this.label = label; this.capability = capability; this.providerHint = providerHint;
        }
        public String id() { return id; }
        public String label() { return label; }
        public Capability capability() { return capability; }
        public String providerHint() { return providerHint; }
    }

    public static final Set<Capability> COMMON = Set.of(Capability.COMMON_FILES,
            Capability.FILE_EXECUTION, Capability.GENOMIC_FILE_CONTROLS,
            Capability.PRESET_SETTINGS, Capability.PROJECT_SETUP);
}
