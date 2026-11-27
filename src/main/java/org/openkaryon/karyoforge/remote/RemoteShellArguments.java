package org.openkaryon.karyoforge.remote;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public final class RemoteShellArguments {
    private RemoteShellArguments() {}

    public static String quote(String value) {
        if (value == null || value.indexOf('\0') >= 0) throw new IllegalArgumentException("Remote values cannot contain NUL.");
        return "'" + value.replace("'", "'\\''") + "'";
    }

    public static String directory(String value) {
        if (value == null || !value.startsWith("/") || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Choose an absolute POSIX working directory on the remote host.");
        }
        return value.replaceAll("/+$", "").isEmpty() ? "/" : value.replaceAll("/+$", "");
    }

    public static String command(List<String> arguments, Map<String, String> variables, boolean inherit) {
        if (arguments.isEmpty() || arguments.getFirst() == null || arguments.getFirst().isBlank()
                || arguments.getFirst().startsWith("-")) throw new IllegalArgumentException("Choose an explicit remote executable.");
        var result = new StringBuilder(inherit ? "/usr/bin/env -- " : "/usr/bin/env -i -- PATH=/usr/bin:/bin ");
        for (var entry : variables.entrySet()) {
            if (entry.getKey() == null || !entry.getKey().matches("[A-Za-z_][A-Za-z0-9_]*")) {
                throw new IllegalArgumentException("Invalid remote environment variable name.");
            }
            result.append(quote(entry.getKey() + "=" + java.util.Objects.requireNonNull(entry.getValue()))).append(' ');
        }
        return result + arguments.stream().map(RemoteShellArguments::quote).collect(Collectors.joining(" "));
    }
}
