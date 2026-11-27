package org.openkaryon.karyoforge.run;

public final class PodmanRunIntegrationTest extends ContainerRuntimeTestCase {
    @Override protected String engineKind() { return "podman"; }
}
