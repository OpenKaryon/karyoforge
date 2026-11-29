package org.openkaryon.karyoforge.setup;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.*;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.util.Key;
import com.jetbrains.python.sdk.PythonSdkUtil;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/** Explicit interpreter probes are bounded; startup calls quick discovery without processes. */
public final class SetupPython {
    private SetupPython() {}
    public enum Source { PROJECT_ENVIRONMENT, CONFIGURED, LAUNCHER, PATH }
    public record Probe(String version, boolean jupyterReady) {}
    public record Candidate(Path executable, Source source, Probe probe) {
        @Override public String toString() {
            return (probe == null ? "Python" : "Python " + probe.version()) + " - " + executable + " (" + source.name().toLowerCase(Locale.ROOT).replace('_', ' ') + ")";
        }
    }
    public static List<Path> roots(Project project) {
        return ReadAction.compute(() -> {
            var roots = new LinkedHashSet<Path>();
            if (project.getBasePath() != null) roots.add(Path.of(project.getBasePath()));
            for (Module module : ModuleManager.getInstance(project).getModules()) if (!module.isDisposed())
                for (var root : ModuleRootManager.getInstance(module).getContentRoots()) {
                    Path path = root.getFileSystem().getNioPath(root); if (path != null) roots.add(path.toAbsolutePath().normalize());
                }
            return List.copyOf(roots);
        });
    }
    public static List<Candidate> quick(List<Path> roots, SetupTools tools, Runnable check) {
        var found = new LinkedHashMap<String, Candidate>();
        for (Path root : roots) for (String name : List.of(".venv", "venv", "env", ".env")) {
            check.run(); Path prefix = root.resolve(name);
            if (!Files.isRegularFile(prefix.resolve("pyvenv.cfg")) && !Files.isDirectory(prefix.resolve("conda-meta"))) continue;
            for (String relative : tools.windows() ? List.of("Scripts/python.exe", "python.exe") : List.of("bin/python3", "bin/python")) {
                Path python = prefix.resolve(relative);
                if (Files.isRegularFile(python)) { add(found, new Candidate(python, Source.PROJECT_ENVIRONMENT, null), tools); break; }
            }
        }
        ReadAction.run(() -> {
            for (var sdk : PythonSdkUtil.getAllSdks()) {
                check.run(); String home = sdk.getHomePath();
                if (home == null || PythonSdkUtil.isRemote(sdk)) continue;
                try { if (Files.isRegularFile(Path.of(home))) add(found, new Candidate(Path.of(home), Source.CONFIGURED, null), tools); }
                catch (java.nio.file.InvalidPathException stale) { }
            }
        });
        for (String name : tools.windows() ? List.of("python") : List.of("python3", "python"))
            for (Path path : tools.find(name, List.of())) { check.run(); add(found, new Candidate(path, Source.PATH, null), tools); }
        return List.copyOf(found.values());
    }
    public static List<Candidate> discover(List<Path> roots, SetupTools tools, Runnable check) {
        var found = new LinkedHashMap<String, Candidate>();
        for (var candidate : quick(roots, tools, check)) add(found, candidate, tools);
        if (tools.windows()) {
            var launchers = tools.find("py", List.of());
            if (!launchers.isEmpty()) {
                String output = capture(launchers.getFirst(), List.of("-0p"), check);
                if (output != null) for (Path python : parseLauncherList(output)) if (Files.isRegularFile(python)) add(found, new Candidate(python, Source.LAUNCHER, null), tools);
            }
        }
        var probed = new ArrayList<Candidate>();
        for (Candidate candidate : found.values()) { check.run(); probed.add(new Candidate(candidate.executable(), candidate.source(), probe(candidate.executable(), check))); }
        return List.copyOf(probed);
    }
    private static void add(Map<String, Candidate> found, Candidate candidate, SetupTools tools) {
        Path path = candidate.executable().toAbsolutePath().normalize();
        if (SetupTools.storeAlias(path)) return;
        String key = path.toString(); if (tools.windows()) key = key.toLowerCase(Locale.ROOT);
        found.putIfAbsent(key, new Candidate(path, candidate.source(), candidate.probe()));
    }
    static List<Path> parseLauncherList(String output) {
        var pattern = java.util.regex.Pattern.compile("(?i)([A-Z]:\\\\.*\\.exe)\\s*$");
        var paths = new ArrayList<Path>();
        for (String line : output.split("\\R")) {
            var match = pattern.matcher(line); if (!match.find()) continue;
            try { paths.add(Path.of(match.group(1))); } catch (java.nio.file.InvalidPathException invalid) { }
        }
        return List.copyOf(paths);
    }
    public static Probe probe(Path executable, Runnable check) {
        String code = "import sys, importlib.util as u; print('%d.%d.%d' % sys.version_info[:3]); print(int(all(u.find_spec(m) is not None for m in ('ipykernel', 'jupyter_client'))))";
        String text = capture(executable, List.of("-I", "-c", code), check);
        if (text == null) return null; String[] lines = text.strip().split("\\R");
        if (lines.length != 2 || !lines[0].matches("\\d+\\.\\d+\\.\\d+") || !Set.of("0", "1").contains(lines[1])) return null;
        return new Probe(lines[0], lines[1].equals("1"));
    }
    static String capture(Path executable, List<String> arguments, Runnable check) {
        check.run(); KillableProcessHandler process;
        try {
            process = new KillableProcessHandler(new GeneralCommandLine(executable.toString()).withParameters(arguments)
                    .withCharset(StandardCharsets.UTF_8).withEnvironment("PYTHONIOENCODING", "utf-8"));
        } catch (ExecutionException unavailable) { return null; }
        process.setShouldDestroyProcessRecursively(true);
        var count = new AtomicLong(); var stdout = new StringBuilder();
        process.addProcessListener(new ProcessListener() {
            @Override public void onTextAvailable(ProcessEvent event, Key outputType) {
                if (count.addAndGet(event.getText().length()) > 65_536) { process.destroyProcess(); return; }
                if (ProcessOutputTypes.STDOUT.equals(outputType)) synchronized (stdout) { stdout.append(event.getText()); }
            }
        });
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(8);
        try {
            process.startNotify();
            while (!process.waitFor(50)) { check.run(); if (System.nanoTime() >= deadline || count.get() > 65_536) return null; }
            check.run(); if (System.nanoTime() >= deadline || count.get() > 65_536 || !Integer.valueOf(0).equals(process.getExitCode())) return null;
            synchronized (stdout) { return stdout.toString(); }
        } finally {
            if (!process.isProcessTerminated()) { process.destroyProcess(); if (!process.waitFor(1_000)) { process.killProcess(); process.waitFor(2_000); } }
        }
    }
}
