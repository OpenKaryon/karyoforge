package org.openkaryon.karyoforge.remote;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record SlurmExecutionPlan(SlurmReceipt receipt, Path localDirectory, SlurmOptions options,
                                 List<String> arguments, Map<String, String> variables, boolean inherit) {
    public SlurmExecutionPlan {
        arguments = List.copyOf(arguments);
        variables = Map.copyOf(variables);
        RemoteShellArguments.command(arguments, variables, inherit);
    }

    public static SlurmExecutionPlan create(RemoteHostProfile profile, Path localDirectory, String directory,
                                            List<String> arguments, Map<String, String> variables, boolean inherit, SlurmOptions options) {
        String cwd = RemoteShellArguments.directory(directory);
        String token = UUID.randomUUID().toString(), logs = options.logDirectory(cwd);
        var receipt = new SlurmReceipt(token, profile, cwd, options.name(), logs + "/" + token + ".out",
                logs + "/" + token + ".err", "", "", "SUBMITTING", null, "", System.currentTimeMillis());
        return new SlurmExecutionPlan(receipt, localDirectory, options, arguments, variables, inherit);
    }

    public SshRequest submitRequest() { return SshRequest.create(receipt.profile(), localDirectory, SlurmCommands.submit(this)); }
    @Override public String toString() { return "Slurm submission " + receipt.token() + " (" + receipt.profile().name() + ")"; }
}
