package org.openkaryon.karyoforge.remote;

import com.intellij.util.execution.ParametersListUtil;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class RemoteToolCommands {
    private RemoteToolCommands() {}

    enum Kind {
        COMMAND("SSH command"), PYTHON("Python probe"), R("R probe");
        final String label;
        Kind(String label) { this.label = label; }
    }

    static SshExecutionPlan prepare(RemoteHostProfile profile, Path localDirectory, String directory,
                                    String command, Kind kind, Map<String, String> environment, boolean inherit) {
        if (profile == null) throw new IllegalArgumentException("Select a saved SSH host first.");
        var argv = new ArrayList<>(ParametersListUtil.parse(command, false, false, true));
        if (argv.isEmpty() || argv.getFirst().isBlank()) throw new IllegalArgumentException("Enter an executable command.");
        if (kind == Kind.PYTHON) argv.addAll(List.of("-c",
                "import sys;print('Executable: '+sys.executable);print('Version: '+sys.version);print('Prefix: '+sys.prefix)"));
        if (kind == Kind.R) argv.addAll(List.of("--vanilla", "-e",
                "cat('Home: ',R.home(),'\\n',sep='');cat('Version: ',R.version.string,'\\n',sep='')"));
        String cwd = directory == null || directory.isBlank() ? profile.workingDirectory() : directory.strip();
        return SshExecutionPlan.create(profile, localDirectory, cwd, argv, environment, inherit);
    }
}
