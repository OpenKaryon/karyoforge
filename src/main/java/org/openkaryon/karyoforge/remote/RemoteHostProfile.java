package org.openkaryon.karyoforge.remote;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.UUID;

/** A saved OpenSSH destination and starting directory, with optional local trust files. */
public record RemoteHostProfile(UUID id, String name, String host, int port, String user, String executable,
                                Path identity, Path knownHosts, String workingDirectory) {
    public RemoteHostProfile {
        Objects.requireNonNull(id, "Remote host ID");
        name = text(name, "profile name", 128);
        host = hostName(text(host, "SSH host or alias", 255));
        if (port < 1 || port > 65535) throw new IllegalArgumentException("Enter an SSH port between 1 and 65535.");
        user = user == null ? "" : user.strip();
        if (!user.isEmpty() && !user.matches("[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}")) {
            throw new IllegalArgumentException("Enter a valid SSH user or leave it empty to use OpenSSH configuration.");
        }
        executable = text(executable, "OpenSSH executable", 4096);
        if (!executable.equals("ssh") && !executable.equalsIgnoreCase("ssh.exe")) {
            Path path = absolute(Path.of(executable), "OpenSSH executable");
            String filename = path.getFileName() == null ? "" : path.getFileName().toString();
            if (!filename.equals("ssh") && !filename.equalsIgnoreCase("ssh.exe")) {
                throw new IllegalArgumentException("Choose an OpenSSH ssh or ssh.exe executable.");
            }
            executable = path.toString();
        }
        if (identity != null) identity = absolute(identity, "SSH identity");
        if (knownHosts != null) knownHosts = absolute(knownHosts, "SSH known-hosts");
        workingDirectory = text(workingDirectory, "remote working directory", 4096);
        if (!workingDirectory.startsWith("/")) {
            throw new IllegalArgumentException("Enter an absolute POSIX working directory.");
        }
    }

    private static String hostName(String value) {
        String host = value.startsWith("[") && value.endsWith("]") ? value.substring(1, value.length() - 1) : value;
        if (host.matches("[A-Za-z0-9][A-Za-z0-9._-]*")) return host;
        if (host.indexOf(':') >= 0 && host.matches("[0-9A-Fa-f:.]+")) {
            try {
                InetAddress.getByName(host);
                return host;
            } catch (UnknownHostException ignored) {
                // Numeric address validation performs no hostname lookup.
            }
        }
        throw new IllegalArgumentException("Enter one SSH alias, host name or numeric IP address.");
    }

    private static Path absolute(Path path, String label) {
        if (!path.isAbsolute() || path.toString().chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Choose an absolute local path for the " + label + ".");
        }
        return path.normalize();
    }

    private static String text(String value, String label, int maximumLength) {
        String text = value == null ? "" : value.strip();
        if (text.isEmpty() || text.length() > maximumLength || text.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Enter a valid " + label + ".");
        }
        return text;
    }

    @Override public String toString() { return name + " (" + host + ")"; }
}
