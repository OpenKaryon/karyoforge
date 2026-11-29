package org.openkaryon.karyoforge.biology.genome;
import java.io.IOException;
import java.util.List;
/** Reuse the production local-resource resolver under the native IDE's null CodeSource loader. */
public final class OwnedVariantTestClasspath {
    private OwnedVariantTestClasspath() {}
    public static String build(Class<?> main, List<Class<?>> dependencies) throws IOException {return GenomeClasspath.build(main, dependencies);}
}
