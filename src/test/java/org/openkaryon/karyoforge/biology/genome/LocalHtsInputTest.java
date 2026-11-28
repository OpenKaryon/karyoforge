package org.openkaryon.karyoforge.biology.genome;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;

public final class LocalHtsInputTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    @Test public void localSeeksRetainTheirCumulativeBudgetAndRespectEof() throws Exception {
        Path path = temp.newFile("index.bai").toPath();Files.write(path, new byte[]{1,2,3,4});
        try (var input = new LocalHtsInput(path, 4, false, () -> {})) {
            assertEquals(4, input.length());assertEquals(path.toString(), input.getSource());
            assertArrayEquals(new byte[]{1,2}, input.readNBytes(2));input.seek(1);
            assertArrayEquals(new byte[]{2,3}, input.readNBytes(2));assertEquals(4, input.bytesRead());
            assertThrows(IOException.class, input::read);input.seek(4);assertTrue(input.eof());assertEquals(-1, input.read());
            assertThrows(IOException.class, () -> input.seek(-1));assertThrows(IOException.class, () -> input.seek(5));
        }
    }
    @Test public void cancellationAppliesToOpenSeekAndRead() throws Exception {
        Path path = temp.newFile().toPath();Files.write(path, new byte[]{1,2});var cancelled = new AtomicBoolean();
        Runnable check = () -> { if (cancelled.get()) throw new CancellationException("owned check"); };
        try (var input = new LocalHtsInput(path, 8, false, check)) {
            cancelled.set(true);assertThrows(CancellationException.class, input::read);
            assertThrows(CancellationException.class, () -> input.seek(1));
        }
        assertThrows(CancellationException.class, () -> new LocalHtsInput(path, 8, false, check));
    }
    @Test public void bgzfReadsReturnRawMembersAndReuseOnlyTheirCurrentCache() throws Exception {
        Path path = fixture("alignment.bam");byte[] expected = Files.readAllBytes(path);
        int first = (expected[16] & 255) + ((expected[17] & 255) << 8) + 1;
        try (var input = new LocalHtsInput(path, expected.length, true, () -> {})) {
            assertArrayEquals(Arrays.copyOfRange(expected, 0, 10), input.readNBytes(10));assertEquals(first, input.bytesRead());
            input.seek(0);assertEquals(expected[0] & 255, input.read());assertEquals(first, input.bytesRead());
            input.seek(first);assertEquals(expected[first] & 255, input.read());assertTrue(input.bytesRead() > first);
            input.seek(0);assertThrows(IOException.class, input::read);
        }
        try (var input = new LocalHtsInput(path, expected.length, true, () -> {})) { assertArrayEquals(expected, input.readAllBytes()); }
    }
    @Test public void malformedAndOversizedBgzfMembersFailBeforeVendorInflation() throws Exception {
        byte[] bytes = resource("alignment.bam");int block = (bytes[16] & 255) + ((bytes[17] & 255) << 8) + 1;
        byte[] isize = bytes.clone();ByteBuffer.wrap(isize, block - 4, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(65_537);
        byte[] flags = bytes.clone();flags[3] = 0;
        for (byte[] invalid : new byte[][]{isize, flags, Arrays.copyOf(bytes, 12), Arrays.copyOf(bytes, block - 1)}) {
            Path path = temp.newFile().toPath();Files.write(path, invalid);
            try (var input = new LocalHtsInput(path, 1_000_000, true, () -> {})) { assertThrows(IOException.class, input::read); }
        }
    }
    @Test public void streamContractAndPhysicalMemberBudgetAreEnforced() throws Exception {
        Path path = fixture("alignment.bam");
        try (var input = new LocalHtsInput(path, 17, true, () -> {})) {
            assertEquals(0, input.read(new byte[0], 0, 0));assertThrows(IndexOutOfBoundsException.class, () -> input.read(new byte[1], 1, 1));
            assertThrows(IOException.class, input::read);assertEquals(0, input.bytesRead());
        }
        assertThrows(IllegalArgumentException.class, () -> new LocalHtsInput(path, 0, false, () -> {}));
        assertThrows(IOException.class, () -> new LocalHtsInput(temp.getRoot().toPath(), 10, false, () -> {}));
    }
    @Test public void sparseSourcesUseBoundedPhysicalSeeksWithoutScanning() throws Exception {
        Path path = temp.newFile().toPath();long offset = 256L * 1024 * 1024;
        try (var channel = java.nio.channels.FileChannel.open(path, java.nio.file.StandardOpenOption.WRITE)) { channel.position(offset);channel.write(ByteBuffer.wrap(new byte[]{42})); }
        try (var input = new LocalHtsInput(path, 1, false, () -> {})) {
            input.seek(offset);assertEquals(42, input.read());assertEquals(1, input.bytesRead());assertTrue(input.eof());
        }
    }
    private Path fixture(String name) throws Exception { Path path = temp.newFile(name).toPath();Files.write(path, resource(name));return path; }
    static byte[] resource(String name) throws Exception { try (var input = LocalHtsInputTest.class.getResourceAsStream("/genome/bam/" + name)) { return java.util.Objects.requireNonNull(input).readAllBytes(); } }
}
