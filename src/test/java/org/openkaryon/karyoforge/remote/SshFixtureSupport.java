package org.openkaryon.karyoforge.remote;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.intellij.execution.ExecutionException;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.util.concurrency.AppExecutorUtil;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Explicitly prepared loopback fixture; every mutable directory has its own owner marker. */
public final class SshFixtureSupport implements AutoCloseable {
    private final RemoteHostProfile profile;
    private final String root;
    private final String rootOwner;
    private final String id = UUID.randomUUID().toString();
    private final String base;
    private final String cwd;
    private final List<ProcessHandler> handlers = new ArrayList<>();

    public SshFixtureSupport() throws Exception {
        var json = JsonParser.parseString(Files.readString(Path.of(System.getProperty("karyoforge.ssh.fixture", "")))).getAsJsonObject();
        require(text(json, "purpose").equals("karyoforge-owned-local-ssh-fixture"), "An owned SSH fixture profile is required.");
        require(text(json, "host").equals("127.0.0.1"), "The SSH fixture must publish only on loopback.");
        rootOwner = UUID.fromString(text(json, "remoteOwner")).toString();
        root = RemoteShellArguments.directory(text(json, "remoteRoot"));
        require(root.endsWith(rootOwner), "The remote fixture directory must include its owner ID.");
        base = root + "/native-" + id;
        cwd = base + "/quoted path's directory";
        profile = new RemoteHostProfile(UUID.randomUUID(), "Owned native SSH fixture", text(json, "host"),
                json.get("port").getAsInt(), text(json, "user"), text(json, "executable"),
                Path.of(text(json, "identity")), Path.of(text(json, "knownHosts")), cwd);
        command("test \"$(cat " + q(root + "/owner") + ")\" = " + q(rootOwner) + " || exit 125\n"
                + "mkdir -m 700 -- " + q(base) + " || exit 125\n"
                + "printf '%s\\n' " + q(id) + " > " + q(base + "/owner") + "\n"
                + "mkdir -m 700 -- " + q(cwd) + "\n").requireSuccess("Prepare native SSH case");
    }

    public RemoteHostProfile profile() { return profile; }
    public String directory() { return cwd; }
    public void track(ProcessHandler handler) { handlers.add(handler); }

    public void write(String name, String source) throws Exception {
        require(name.matches("[A-Za-z0-9][A-Za-z0-9_.-]*"), "Choose a single fixture file name.");
        command("printf '%s' " + q(source) + " > " + q(cwd + "/" + name) + "\n").requireSuccess("Prepare remote script");
    }

    public String read(String name) throws Exception {
        require(name.matches("[A-Za-z0-9][A-Za-z0-9_.-]*"), "Choose a single fixture file name.");
        var result = command("cat -- " + q(cwd + "/" + name) + "\n");
        result.requireSuccess("Read owned remote result");
        return result.stdout().text();
    }

    public RemoteRequestProcess.Result command(String source) {
        return capture(SshRequest.create(profile, null, source));
    }

    public RemoteRequestProcess.Result python(String source) {
        return command("cd " + q(cwd) + " || exit 125\n"
                + RemoteShellArguments.command(List.of("python3", "-c", source), Map.of(), true) + "\n");
    }

    public static RemoteRequestProcess.Result capture(SshRequest request) {
        return PlatformTestUtil.waitForFuture(AppExecutorUtil.getAppExecutorService().submit(
                () -> RemoteRequestProcess.capture(request, Duration.ofSeconds(20))), 25_000);
    }

    @Override public void close() throws Exception {
        for (var handler : handlers) {
            if (!handler.isProcessTerminated()) handler.destroyProcess();
            PlatformTestUtil.waitWithEventsDispatching("The owned native SSH handler finishes", handler::isProcessTerminated, 35);
        }
        String listing = """
                import json,re
                from pathlib import Path
                parent=Path('.karyoforge-runs')
                ids=[]
                if parent.exists():
                    assert not parent.is_symlink()
                    for folder in parent.iterdir():
                        assert not folder.is_symlink() and re.fullmatch('(?:ssh|slurm)-[a-f0-9-]{36}', folder.name)
                        kind,token=folder.name.split('-',1)
                        assert (folder/'owner').read_text().strip()==token
                        ids.append({'kind':kind,'token':token})
                print(json.dumps(ids))
                """;
        var scanned = python(listing);
        scanned.requireSuccess("List owned native SSH receipts");
        for (var item : JsonParser.parseString(scanned.stdout().text()).getAsJsonArray()) {
            var entry = item.getAsJsonObject();
            String token = UUID.fromString(entry.get("token").getAsString()).toString();
            if (entry.get("kind").getAsString().equals("ssh")) {
                capture(SshRequest.create(profile, null, SshScripts.cancel(cwd, token))).requireSuccess("Confirm owned native SSH cancellation");
            } else {
                var receipt = new SlurmReceipt(token, profile, cwd, "Owned fixture cleanup", cwd + "/" + token + ".out",
                        cwd + "/" + token + ".err", "", "", "UNKNOWN", null, "", 0);
                var recovered = capture(SlurmCommands.recover(receipt, null));
                recovered.requireSuccess("Recover the owned fixture scheduler receipt");
                if (recovered.stdout().text().contains("KARYOFORGE_SLURM_PREEMPTED " + token)) continue;
                var known = receipt.withJob(SlurmCommands.acknowledgement(recovered.stdout().text(), receipt), "");
                capture(SlurmCommands.cancelSubmission(known, null)).requireSuccess("Cancel the owned fixture scheduler job");
                boolean ended = false;
                for (int attempt = 0; attempt < 20; attempt++) {
                    var status = PlatformTestUtil.waitForFuture(AppExecutorUtil.getAppExecutorService().submit(
                            () -> SlurmJobService.query(known, null)), 25_000);
                    if (status.terminal()) { ended = true; break; }
                    Thread.sleep(100);
                }
                require(ended, "The owned fixture scheduler job is still active.");
            }
        }
        String removal = """
                import shutil
                from pathlib import Path
                root=Path(__ROOT__)
                base=Path(__BASE__)
                assert root.joinpath('owner').read_text()==__ROOT_OWNER__
                assert not base.is_symlink() and base.resolve().parent==root.resolve()
                assert base.joinpath('owner').read_text().strip()==__OWNER__
                assert shutil.rmtree.avoids_symlink_attacks
                shutil.rmtree(base)
                """.replace("__ROOT__", new com.google.gson.Gson().toJson(root))
                .replace("__BASE__", new com.google.gson.Gson().toJson(base))
                .replace("__ROOT_OWNER__", new com.google.gson.Gson().toJson(rootOwner))
                .replace("__OWNER__", new com.google.gson.Gson().toJson(id));
        python(removal).requireSuccess("Remove owned native SSH case");
    }

    private static String text(JsonObject json, String name) { return json.get(name).getAsString(); }
    private static String q(String value) { return RemoteShellArguments.quote(value); }
    private static void require(boolean value, String message) throws ExecutionException {
        if (!value) throw new ExecutionException(message);
    }
}
