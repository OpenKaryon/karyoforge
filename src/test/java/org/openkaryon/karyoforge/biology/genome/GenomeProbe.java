package org.openkaryon.karyoforge.biology.genome;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;

/** Owned subprocess fixtures exercise the real launcher without user runtimes or services. */
public final class GenomeProbe {
    public static void main(String[] args) throws Exception {
        var region = new GenomeRegion("chr1", 1, 4);
        switch (args[0]) {
            case "parent" -> {
                var result = GenomeProcess.execute(GenomeProbe.class, List.of("describe", "two words", "", "literal;$()"), region, () -> {}, Duration.ofSeconds(20));
                GenomeWire.write(System.out, result);
            }
            case "sleep" -> { Files.writeString(Path.of(args[1]), Long.toString(ProcessHandle.current().pid())); Thread.sleep(300000); }
            case "fork" -> {
                Files.writeString(Path.of(args[1]), Long.toString(ProcessHandle.current().pid()));
                new ProcessBuilder(java(), "-Xmx32m", "-cp", GenomeClasspath.build(GenomeProbe.class, List.of()), GenomeProbe.class.getName(), "sleep", args[2]).start();
                Thread.sleep(300000);
            }
            case "noise" -> { System.out.print("invalid response"); System.out.flush(); Thread.sleep(300000); }
            case "stderr" -> { System.err.write(new byte[65537]); System.err.flush(); Thread.sleep(300000); }
            case "exit" -> { System.err.print("owned decoder failure"); System.exit(7); }
            default -> {
                if (args[0].equals("wrong")) region = new GenomeRegion("chr2", 1, 4);
                String text = "heap=" + Runtime.getRuntime().maxMemory() + ";configuredHeap=" + java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean.class).getVMOption("MaxHeapSize").getValue() + ";ambient=" + System.getProperty("org.openkaryon.karyoforge.genome.ambient") + ";ambient2=" + System.getProperty("org.openkaryon.karyoforge.genome.ambient2")
                        + ";args=" + String.join("|", Arrays.copyOfRange(args, 1, args.length)) + ";flags=" + String.join(" ", java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments());
                GenomeWire.write(System.out, new GenomeResult(region, "owned process fixture", List.of(new GenomeResult.Item("reference", "owned", 1, 4, false, text)), List.of(), false, 0, 0));
            }
        }
    }
    static String java() { return Path.of(System.getProperty("java.home"), "bin", System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").toString(); }
}
