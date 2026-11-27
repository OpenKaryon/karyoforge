package org.openkaryon.karyoforge.remote;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.openapi.util.SystemInfo;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public record SshRequest(GeneralCommandLine command, String input) {
    public SshRequest {
        if (input == null || input.indexOf('\0') >= 0 || input.getBytes(StandardCharsets.UTF_8).length > 2 * 1024 * 1024) {
            throw new IllegalArgumentException("The remote control request exceeds its 2 MiB input limit or contains NUL.");
        }
    }

    public static SshRequest create(RemoteHostProfile profile, Path localDirectory, String input) {
        var args = new ArrayList<>(List.of("-T", "-o", "BatchMode=yes", "-o", "StrictHostKeyChecking=yes",
                "-o", "ConnectTimeout=15", "-o", "ServerAliveInterval=15", "-o", "ServerAliveCountMax=2",
                "-o", "ControlMaster=no", "-o", "ControlPath=none", "-p", Integer.toString(profile.port())));
        if (!profile.user().isEmpty()) args.addAll(List.of("-l", profile.user()));
        if (profile.identity() != null) args.addAll(List.of("-o", "IdentitiesOnly=yes", "-i", profile.identity().toString()));
        if (profile.knownHosts() != null) {
            String path = profile.knownHosts().toString();
            if (SystemInfo.isWindows) path = path.replace('\\', '/');
            path = path.replace("\\", "\\\\").replace("\"", "\\\"");
            args.addAll(List.of("-o", "UserKnownHostsFile=\"" + path + "\""));
        }
        args.addAll(List.of("--", profile.host(), "/bin/sh -s"));
        var line = new GeneralCommandLine(profile.executable()).withParameters(args).withCharset(StandardCharsets.UTF_8)
                .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE);
        if (localDirectory != null) line.withWorkDirectory(localDirectory.toFile());
        return new SshRequest(line, input);
    }

    @Override public String toString() { return "OpenSSH control request"; }
}
