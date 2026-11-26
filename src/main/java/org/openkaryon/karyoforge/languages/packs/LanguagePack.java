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
    CSHARP("csharp", "C#", "Select the installed C# server and its matching .NET SDK.", ".cs", ".csx", ".cake");

    private final String key;
    private final String label;
    private final String executableHint;
    private final List<String> suffixes;

    LanguagePack(String key, String label, String executableHint, String... suffixes) {
        this.key = key;
        this.label = label;
        this.executableHint = executableHint;
        this.suffixes = List.of(suffixes);
    }

    public String key() { return key; }
    public String serverId() { return "org.openkaryon.karyoforge.pack." + key; }
    public String executableHint() { return executableHint; }

    public boolean accepts(VirtualFile file) {
        return file.isInLocalFileSystem() && !file.isDirectory() && accepts(file.getName());
    }

    public boolean accepts(String name) {
        String fileName = name.toLowerCase(Locale.ROOT);
        return suffixes.stream().anyMatch(fileName::endsWith);
    }

    @Override public String toString() { return label; }
}
