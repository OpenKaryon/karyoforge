package org.openkaryon.karyoforge.data.process;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.nio.charset.StandardCharsets;
/** JVM-only test commands; no IDE classes, network listeners or ambient runtime discovery. */
public final class OwnedJavaProbe {
    static String java() {return Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();}
    public static void main(String[] args) throws Exception {
        if(args[0].equals("describe")) {
            String input=new String(System.in.readAllBytes(),StandardCharsets.UTF_8);
            System.out.print("heap="+Runtime.getRuntime().maxMemory()+";ambient="+System.getProperty("org.openkaryon.ambient")+";stdin="+input+";args="+String.join("|",java.util.Arrays.copyOfRange(args,1,args.length))+";options="+java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments());return;
        }
        if(args[0].equals("parent")) {
            String result=OwnedJavaProcess.execute(OwnedJavaProbe.class,List.of("describe"),List.of(),OwnedJavaProcess.Profile.VARIANT,Duration.ofSeconds(15),output->output.write("literal;$()".getBytes(StandardCharsets.UTF_8)),input->new String(input.readAllBytes(),StandardCharsets.UTF_8),()->{});System.out.print(result);return;
        }
        Files.writeString(Path.of(args[1]),Long.toString(ProcessHandle.current().pid()));
        if(args[0].equals("fork"))new ProcessBuilder(java(),"-Xmx32m","-cp",OwnedClasspath.build(OwnedJavaProbe.class,List.of()),OwnedJavaProbe.class.getName(),"sleep",args[2]).start();
        Thread.sleep(60000);
    }
}
