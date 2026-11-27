package org.openkaryon.karyoforge.run;

public final class DockerRunIntegrationTest extends ContainerRuntimeTestCase {
    @Override protected String engineKind() { return "docker"; }
}
