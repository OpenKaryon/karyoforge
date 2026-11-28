package org.openkaryon.karyoforge.remote;

import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class SshLifecycleTest extends BasePlatformTestCase {
    public void testDisposalBeforeNotificationPreventsAnyTransportFromStarting() throws Exception {
        try (var listener = new ServerSocket(0)) {
            listener.setSoTimeout(150);
            var profile = new RemoteHostProfile(UUID.randomUUID(), "Unused loopback profile", "127.0.0.1",
                    listener.getLocalPort(), "", "ssh", null, null, "/unused");
            var plan = SshExecutionPlan.create(profile, null, "/unused", List.of("python3"), Map.of(), false);
            var handler = new ManagedSshProcessHandler(plan);
            var lifetime = new RemoteProcessLifetime();
            lifetime.own(handler, handler::requestCancellation);
            lifetime.dispose();
            handler.startNotify();
            PlatformTestUtil.waitWithEventsDispatching("The never-started SSH execution is cancelled", handler::isProcessTerminated, 5);
            assertEquals(130, handler.getExitCode().intValue());
            assertNull(handler.getUserData(ManagedSshProcessHandler.TRANSPORT_PID));
            assertEquals(Boolean.TRUE, handler.getUserData(ManagedSshProcessHandler.REMOTE_CLEANUP).get());
            assertThrows(SocketTimeoutException.class, listener::accept);
        }
    }
}
