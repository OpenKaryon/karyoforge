package org.openkaryon.karyoforge.biology.genome;
import org.openkaryon.karyoforge.data.process.OwnedClasspath;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
/** Genomic protocol dependencies over the shared guarded local-code resolver. */
final class GenomeClasspath {
    private GenomeClasspath() {}
    static String build(Class<?> main, List<Class<?>> dependencies) throws IOException {
        var owned = new java.util.ArrayList<Class<?>>();owned.add(GenomeWire.class);owned.addAll(dependencies);return OwnedClasspath.build(main, owned);
    }
    static Path location(Class<?> type) throws IOException {return OwnedClasspath.location(type);}
    static Path resourceLocation(java.net.URL resource, String name) throws IOException {return OwnedClasspath.resourceLocation(resource, name);}
}
