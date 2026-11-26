package org.openkaryon.karyoforge.languages.packs;

import com.intellij.openapi.vfs.VirtualFile;

import java.util.Locale;

public enum LanguagePack {
    GO("go", "Go", ".go", "Select the installed gopls executable."),
    RUST("rust", "Rust", ".rs", "Select rust-analyzer from your installed Rust toolchain.");

    private final String key;
    private final String label;
    private final String extension;
    private final String executableHint;

    LanguagePack(String key, String label, String extension, String executableHint) {
        this.key = key;
        this.label = label;
        this.extension = extension;
        this.executableHint = executableHint;
    }

    public String key() { return key; }
    public String serverId() { return "org.openkaryon.karyoforge.pack." + key; }
    public String executableHint() { return executableHint; }

    public boolean accepts(VirtualFile file) {
        return file.isInLocalFileSystem() && !file.isDirectory() && accepts(file.getName());
    }

    public boolean accepts(String name) {
        return name.toLowerCase(Locale.ROOT).endsWith(extension);
    }

    @Override public String toString() { return label; }
}
