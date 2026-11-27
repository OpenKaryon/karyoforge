package org.openkaryon.karyoforge.remote;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record SshExecutionPlan(RemoteHostProfile profile, Path localDirectory, String directory,
                               String id, String script, String cancellation, String status) {
    public static SshExecutionPlan create(RemoteHostProfile profile, Path localDirectory, String directory,
                                          List<String> arguments, Map<String, String> variables, boolean inherit) {
        String cwd = RemoteShellArguments.directory(directory);
        String id = UUID.randomUUID().toString();
        String command = RemoteShellArguments.command(List.copyOf(arguments), Map.copyOf(variables), inherit);
        return new SshExecutionPlan(profile, localDirectory, cwd, id,
                SshScripts.start(cwd, id, command), SshScripts.cancel(cwd, id), SshScripts.status(cwd, id));
    }

    public SshRequest startRequest() { return SshRequest.create(profile, localDirectory, script); }
    public SshRequest cancelRequest() { return SshRequest.create(profile, localDirectory, cancellation); }
    public SshRequest statusRequest() { return SshRequest.create(profile, localDirectory, status); }
    public String receipt() { return directory.replaceAll("/+$", "") + "/.karyoforge-runs/ssh-" + id; }

    @Override public String toString() { return "SSH execution " + id + " (" + profile.name() + ")"; }
}
