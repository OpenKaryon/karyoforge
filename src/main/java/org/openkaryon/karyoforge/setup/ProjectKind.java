package org.openkaryon.karyoforge.setup;

import org.openkaryon.karyoforge.languages.packs.LanguagePack;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Technology evidence from names only, independent of workspace usage roles. */
public enum ProjectKind {
    PYTHON("Python", null, Set.of("pyproject.toml", "setup.py", "setup.cfg", "requirements.txt", "pipfile", "tox.ini"), ".py", ".pyi"),
    JUPYTER("Jupyter notebooks", null, Set.of(), ".ipynb"),
    R("R", null, Set.of("description", "renv.lock", ".rprofile"), ".r", ".rmd", ".rproj"),
    NEXTFLOW("Nextflow", null, Set.of("nextflow.config"), ".nf"),
    SNAKEMAKE("Snakemake", null, Set.of("snakefile"), ".smk"),
    WDL("WDL", LanguagePack.WDL, Set.of()),
    CWL("CWL", LanguagePack.CWL, Set.of()),
    FORTRAN("Fortran", LanguagePack.FORTRAN, Set.of("fpm.toml")),
    HASKELL("Haskell", LanguagePack.HASKELL, Set.of("stack.yaml", "cabal.project", "package.yaml"), ".cabal"),
    JULIA("Julia", LanguagePack.JULIA, Set.of("project.toml", "juliaproject.toml")),
    GO("Go", LanguagePack.GO, Set.of("go.mod", "go.work")),
    RUST("Rust", LanguagePack.RUST, Set.of("cargo.toml")),
    C_CPP("C / C++", LanguagePack.C_CPP, Set.of("cmakelists.txt", "compile_commands.json", "meson.build")),
    CSHARP("C#", LanguagePack.CSHARP, Set.of("global.json"), ".csproj", ".sln", ".slnx"),
    PHP("PHP", LanguagePack.PHP, Set.of("composer.json")),
    MAKEFILE("Makefile", LanguagePack.MAKEFILE, Set.of()),
    M68K("Motorola 68k assembly", LanguagePack.M68K, Set.of());

    private final String title;
    private final LanguagePack pack;
    private final Set<String> markers;
    private final List<String> suffixes;
    ProjectKind(String title, LanguagePack pack, Set<String> markers, String... suffixes) {
        this.title = title; this.pack = pack; this.markers = markers; this.suffixes = List.of(suffixes);
    }
    public LanguagePack pack() { return pack; }
    public boolean accepts(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return markers.contains(lower) || suffixes.stream().anyMatch(lower::endsWith) || pack != null && pack.accepts(name);
    }
    @Override public String toString() { return title; }
}
