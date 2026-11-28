package org.openkaryon.karyoforge.remote;

import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.xmlb.XmlSerializer;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

public final class SlurmModelTest extends BasePlatformTestCase {
    public void testOptionsAndSubmissionIdsRejectInvalidValues() {
        assertEquals("/remote/logs", new SlurmOptions("job", "", "01:00", 1, "2G", "nested/../logs").logDirectory("/remote"));
        assertThrows(IllegalArgumentException.class, () -> new SlurmOptions("job", "--other", "00:01:00", 1, "", ""));
        assertThrows(IllegalArgumentException.class, () -> new SlurmOptions("job", "", "bad", 1, "", ""));
        assertThrows(IllegalArgumentException.class, () -> new SlurmOptions("job", "", "00:01:00", 0, "", ""));
        assertEquals("alpha", SlurmJob.submitted("42;alpha").cluster());
        for (String invalid : List.of("0", "42 extra", "42;--other", "42\n43")) {
            assertThrows(IllegalArgumentException.class, () -> SlurmJob.submitted(invalid));
        }
        assertEquals(1, new SlurmJob("42", "", "COMPLETED", null).processExitCode());
        assertEquals(Integer.valueOf(7), SlurmJob.waitExit("1792"));
        assertEquals(Integer.valueOf(143), SlurmJob.accountingExit("0:15"));
        assertNull(SlurmJob.waitExit("65536"));
        assertNull(SlurmJob.waitExit("128"));
    }

    public void testWorkspaceSerializationKeepsTheOriginalHostAndDoesNotConnect() throws Exception {
        try (var listener = new ServerSocket(0)) {
            listener.setSoTimeout(150);
            var receipt = plan(listener.getLocalPort()).receipt().withJob(SlurmJob.submitted("42;alpha"), "");
            var service = new SlurmJobService();
            service.record(receipt);
            var xml = XmlSerializer.serialize(service.getState());
            var restored = new SlurmJobService();
            restored.loadState(XmlSerializer.deserialize(xml, SlurmJobService.Snapshot.class));
            assertEquals(List.of(receipt), restored.receipts());
            var saved = restored.getState();
            saved.jobs.getFirst().host.port = 2222;
            assertEquals(listener.getLocalPort(), restored.receipts().getFirst().profile().port());
            assertThrows(UnsupportedOperationException.class, () -> restored.receipts().clear());
            assertThrows(SocketTimeoutException.class, listener::accept);
        }
    }

    public void testInvalidPersistedLogIdentityCannotReplaceAValidReceipt() {
        var receipt = plan(22).receipt().withJob(SlurmJob.submitted("42"), "");
        var service = new SlurmJobService();
        service.record(receipt);
        var snapshot = service.getState();
        var invalid = SlurmJobService.SavedJob.from(receipt);
        invalid.stdout = "/unrelated/data.txt";
        snapshot.jobs.add(invalid);
        snapshot.jobs.add(null);
        var restored = new SlurmJobService();
        restored.loadState(snapshot);
        assertEquals(List.of(receipt), restored.receipts());
    }

    public void testDedicatedOwnershipColumnsDefeatJobNameAndDuplicateIdSpoofing() {
        var r = plan(22).receipt().withJob(SlurmJob.submitted("42"), "");
        assertNull(SlurmJobService.ownedQueue("42|RUNNING " + r.comment() + "|other", r, false));
        assertNull(SlurmJobService.ownedQueue("43|RUNNING|" + r.comment(), r, false));
        assertNull(SlurmJobService.ownedAccounting("42|COMPLETED|0:0|other|" + r.stdout(), r));
        assertEquals(Integer.valueOf(7), SlurmJobService.ownedAccounting("42|FAILED|7:0||" + r.stdout(), r).exitCode());
        assertEquals("UNKNOWN", SlurmJobService.ownedAccounting(
                "42|COMPLETED|0:0|" + r.comment() + "|" + r.stdout() + "\n42|FAILED|7:0|" + r.comment() + "|" + r.stdout(), r).state());
    }

    public void testMissingAccountingUsesOwnedControllerStatusAndDisappearanceStaysUnknown() throws Exception {
        var r = plan(22).receipt().withJob(SlurmJob.submitted("42"), "");
        var count = new AtomicInteger();
        var status = SlurmJobService.query(r, null, request -> switch (count.getAndIncrement()) {
            case 0 -> result(0, "", "");
            case 1 -> result(1, "", "Accounting is disabled");
            default -> result(0, "42|FAILED|" + r.comment() + "|1792", "");
        });
        assertEquals("FAILED", status.state());
        assertEquals(Integer.valueOf(7), status.exitCode());
        assertEquals(3, count.get());
        status = SlurmJobService.query(r, null, request -> result(0, "", ""));
        assertEquals("UNKNOWN", status.state());
        assertNull(status.exitCode());
    }

    public void testUtf8LogFragmentsAndSkippedGapsKeepCharacterBoundaries() {
        var decoder = new SlurmProcessHandler.Utf8Chunks();
        String expected = "x€😀漢";
        var text = new StringBuilder();
        for (byte value : expected.getBytes(StandardCharsets.UTF_8)) text.append(decoder.decode(new byte[]{value}));
        text.append(decoder.finish());
        assertEquals(expected, text.toString());
        decoder = new SlurmProcessHandler.Utf8Chunks();
        assertEquals("", decoder.decode(new byte[]{(byte) 0xe2}));
        assertEquals("\ufffd", decoder.gap());
        assertEquals("next", decoder.decode("next".getBytes(StandardCharsets.UTF_8)) + decoder.finish());
    }

    public void testPreStartCancellationDoesNotContactTheHost() throws Exception {
        try (var listener = new ServerSocket(0)) {
            listener.setSoTimeout(150);
            var handler = SlurmProcessHandler.create(getProject(), plan(listener.getLocalPort()));
            handler.requestCancellation();
            handler.startNotify();
            PlatformTestUtil.waitWithEventsDispatching("The never-submitted Slurm process finishes", handler::isProcessTerminated, 5);
            assertEquals(130, handler.getExitCode().intValue());
            assertEquals(Boolean.TRUE, handler.getUserData(SlurmProcessHandler.REMOTE_TERMINAL).get());
            assertThrows(SocketTimeoutException.class, listener::accept);
        }
    }

    private SlurmExecutionPlan plan(int port) {
        var profile = new RemoteHostProfile(UUID.randomUUID(), "Owned model fixture", "127.0.0.1", port, "fixture", "ssh", null, null, "/remote");
        return SlurmExecutionPlan.create(profile, null, "/remote", List.of("python3", "main.py"), Map.of(), false,
                new SlurmOptions("owned job", "", "00:01:00", 1, "", "/remote/logs|with percent%"));
    }

    private static RemoteRequestProcess.Result result(int code, String out, String err) {
        byte[] stdout = out.getBytes(StandardCharsets.UTF_8), stderr = err.getBytes(StandardCharsets.UTF_8);
        return new RemoteRequestProcess.Result(code, false, true, 0,
                new RemoteRequestProcess.Output(stdout, stdout.length), new RemoteRequestProcess.Output(stderr, stderr.length));
    }
}
