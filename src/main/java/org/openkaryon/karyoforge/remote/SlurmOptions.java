package org.openkaryon.karyoforge.remote;

import java.util.ArrayDeque;

public record SlurmOptions(String name, String partition, String time, int cpus, String memory, String logs) {
    public SlurmOptions {
        name = text(name);
        partition = text(partition);
        time = text(time);
        memory = text(memory);
        logs = text(logs);
        if (name.isBlank() || name.length() > 512) throw new IllegalArgumentException("Enter a Slurm job name.");
        if (!partition.isEmpty() && !partition.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*")) throw new IllegalArgumentException("Enter one Slurm partition.");
        if (!time.matches("(?:[0-9]+-)?[0-9]+(?::[0-9]{1,2}){0,2}")) throw new IllegalArgumentException("Enter a Slurm time limit such as 00:30:00.");
        if (cpus < 1) throw new IllegalArgumentException("CPUs per task must be positive.");
        if (!memory.isEmpty() && !memory.matches("[0-9]+[KMGTPkmgpt]?")) throw new IllegalArgumentException("Enter Slurm memory such as 2G.");
    }

    public static SlurmOptions defaults() { return new SlurmOptions("KaryoForge", "", "00:30:00", 1, "", ""); }

    public String logDirectory(String cwd) {
        String value = logs.isEmpty() ? ".karyoforge-slurm" : logs;
        return absolute(cwd, value);
    }

    static String absolute(String cwd, String value) {
        String joined = value.startsWith("/") ? value : RemoteShellArguments.directory(cwd) + "/" + value;
        var parts = new ArrayDeque<String>();
        for (String part : joined.split("/")) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..")) { if (!parts.isEmpty()) parts.removeLast(); }
            else parts.addLast(part);
        }
        return RemoteShellArguments.directory("/" + String.join("/", parts));
    }

    private static String text(String value) {
        String result = value == null ? "" : value.strip();
        if (result.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("Slurm options cannot contain control characters.");
        return result;
    }
}
