package org.openkaryon.karyoforge.languages.packs;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class FortlsIntegrationTest extends NativeLanguageServerTestCase {
    public void testFortlsResolvesAFixedFormModuleFromFreeFormSourceAndRefreshesDiagnostics() throws Exception {
        Path server = Path.of(System.getProperty("karyoforge.fortls.executable")).toAbsolutePath();
        assertTrue("Supply an installed fortls with -PfortlsExecutable", Files.isRegularFile(server));
        var declaration = myFixture.addFileToProject("geometry.F", """
                      MODULE geometry
                      CONTAINS
                      REAL FUNCTION area(side)
                      REAL, INTENT(IN) :: side
                      area = side * side
                      END FUNCTION area
                      END MODULE geometry
                """).getVirtualFile();
        String source = """
                program sample
                  use geometry
                  use missing_fixture
                  implicit none
                  print *, area(2.0)
                end program sample
                """;
        var caller = myFixture.addFileToProject("main.f90", source).getVirtualFile();
        var profile = new LanguagePackSettings.Profile();
        profile.enabled = true;
        profile.executable = server.toString();
        profile.arguments.addAll(List.of("--disable_autoupdate", "--nthreads", "1"));
        verifyServer(LanguagePack.FORTRAN, profile, new Fixture(caller, declaration, "area(", "missing_fixture",
                "sample", source.replace("  use missing_fixture\n", ""), true), declaration);
    }
}
