package org.openkaryon.karyoforge.languages.packs;

import com.intellij.openapi.vfs.VirtualFile;

import java.util.List;
import java.util.Locale;

public enum LanguagePack {
    GO("go", "Go", "Select the installed gopls executable.", ".go"),
    RUST("rust", "Rust", "Select rust-analyzer from your installed Rust toolchain.", ".rs"),
    C_CPP("c-cpp", "C / C++", "Select clangd from your installed LLVM toolchain.",
            ".c", ".i", ".cpp", ".cc", ".cxx", ".c++", ".cppm", ".ccm", ".cxxm", ".c++m",
            ".hpp", ".hh", ".hxx", ".h++", ".h", ".ii", ".ino", ".inl", ".ipp", ".ixx",
            ".tpp", ".txx", ".hpp.in", ".h.in"),
    CSHARP("csharp", "C#", "Select the installed C# server and its matching .NET SDK.", ".cs", ".csx", ".cake"),
    PHP("php", "PHP", "Select PHP or a launcher for an installed Phpactor language server.",
            ".php", ".php4", ".php5", ".phtml", ".ctp"),
    FORTRAN("fortran", "Fortran", "Select the installed fortls executable.",
            ".f90", ".f95", ".f03", ".f08", ".f18", ".fpp", ".pf", ".fypp", ".f", ".f77", ".for"),
    WDL("wdl", "WDL", "Select the installed Sprocket executable.", ".wdl"),
    CWL("cwl", "CWL", "Select the installed Benten executable or its Python interpreter.", ".cwl"),
    HASKELL("haskell", "Haskell", "Select the installed Haskell Language Server wrapper.",
            ".hs", ".hsig", ".hs-boot"),
    JULIA("julia", "Julia", "Select the installed Julia executable.", ".jl"),
    M68K("m68k", "Motorola 68k", "Select Node or a compatible Motorola 68k language server.",
            ".m68k", ".68k", ".asm68k"),
    MAKEFILE("makefile", "Makefile", "Select the installed Makefile language server.",
            "Makefile", "makefile", "GNUmakefile", "OCamlMakefile", ".mk", ".mak");

    private final String key;
    private final String label;
    private final String executableHint;
    private final List<String> fileNamesAndSuffixes;

    LanguagePack(String key, String label, String executableHint, String... fileNamesAndSuffixes) {
        this.key = key;
        this.label = label;
        this.executableHint = executableHint;
        this.fileNamesAndSuffixes = List.of(fileNamesAndSuffixes);
    }

    public String key() { return key; }
    public String serverId() { return "org.openkaryon.karyoforge.pack." + key; }
    public String executableHint() { return executableHint; }

    public boolean accepts(VirtualFile file) {
        return file.isInLocalFileSystem() && !file.isDirectory() && accepts(file.getName());
    }

    public boolean accepts(String name) {
        String fileName = name.toLowerCase(Locale.ROOT);
        return fileNamesAndSuffixes.stream().anyMatch(pattern ->
                pattern.startsWith(".") ? fileName.endsWith(pattern) : pattern.equals(name));
    }

    @Override public String toString() { return label; }
}
