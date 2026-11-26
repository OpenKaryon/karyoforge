package org.openkaryon.karyoforge.notebook.runtime;

import java.util.regex.Pattern;

/** Display metadata only. The local bridge resolves a registered name when explicitly run. */
public record NotebookKernelSpec(String name, String displayName, String language) {
    private static final Pattern NAME = Pattern.compile("[a-z0-9._-]{1,128}");
    public static final NotebookKernelSpec EXACT_PYTHON = new NotebookKernelSpec("", "Exact selected Python", "python");

    public static boolean validName(String value) {
        return value != null && NAME.matcher(value).matches();
    }

    @Override
    public String toString() {
        return name.isEmpty() || name.equals(displayName) ? displayName : name + " · " + displayName;
    }
}
