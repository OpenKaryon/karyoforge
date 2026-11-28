package org.openkaryon.karyoforge.biology.genome;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** A streamed existing GZI maps logical bytes to a single BGZF block, without a prefix scan. */
final class GziIndex {
    static final long MAX_BYTES = 64L * 1024 * 1024;
    record Location(long virtualOffset, long indexBytes) {}
    private GziIndex() {}

    static Location locate(Path source, Path index, long logical, Runnable cancellation) throws IOException {
        if (logical < 0) throw new IOException("Negative indexed FASTA byte offset.");
        cancellation.run();
        var dataBefore = GenomeFiles.snapshot(source);
        var indexBefore = GenomeFiles.snapshot(index);
        if (indexBefore.modified().compareTo(dataBefore.modified()) < 0) throw new IOException("The GZI index is older than its compressed FASTA source.");
        long size = indexBefore.size();
        if (size < 8 || size > MAX_BYTES || (size - 8) % 16 != 0) throw new IOException("GZI requires an exact count and offset pairs within its 64 MiB limit.");
        long compressed = 0, decoded = 0, previousCompressed = 0, previousDecoded = 0;
        try (var stream = new Input(index, size, cancellation)) {
            long count = stream.number();
            if (count < 0 || count != (size - 8) / 16) throw new IOException("GZI entry count differs from its bounded file length.");
            for (long entry = 0; entry < count; entry++) {
                cancellation.run();
                long nextCompressed = stream.number(), nextDecoded = stream.number();
                boolean explicitOrigin = entry == 0 && nextCompressed == 0 && nextDecoded == 0;
                if (!explicitOrigin && (nextCompressed <= previousCompressed || nextDecoded <= previousDecoded)
                        || nextCompressed < 0 || nextDecoded < 0 || nextCompressed >= dataBefore.size()
                        || nextCompressed > (Long.MAX_VALUE >>> 16)) throw new IOException("GZI offsets must increase within the supported local BGZF source.");
                previousCompressed = nextCompressed; previousDecoded = nextDecoded;
                if (nextDecoded <= logical) { compressed = nextCompressed; decoded = nextDecoded; }
            }
        }
        long within = logical - decoded;
        if (within > 65_535) throw new IOException("The GZI index has no BGZF block mapping for this FASTA offset.");
        cancellation.run();
        GenomeFiles.unchanged(source, dataBefore); GenomeFiles.unchanged(index, indexBefore);
        return new Location((compressed << 16) | within, size);
    }

    private static final class Input implements AutoCloseable {
        private final FileChannel source;
        private final ByteBuffer bytes = ByteBuffer.allocate(32 * 1024).order(ByteOrder.LITTLE_ENDIAN);
        private final long size;
        private final Runnable cancellation;
        Input(Path path, long size, Runnable cancellation) throws IOException {
            source = FileChannel.open(path, StandardOpenOption.READ); this.size = size; this.cancellation = cancellation; bytes.limit(0);
        }
        long number() throws IOException {
            if (bytes.remaining() < Long.BYTES) {
                cancellation.run(); bytes.compact();
                int maximum = (int) Math.min(bytes.remaining(), size - source.position());
                bytes.limit(bytes.position() + maximum);
                while (bytes.hasRemaining()) {
                    cancellation.run();
                    if (source.read(bytes) < 0) throw new IOException("Truncated GZI offset pair.");
                }
                bytes.flip();
            }
            if (bytes.remaining() < Long.BYTES) throw new IOException("Truncated GZI offset value.");
            return bytes.getLong();
        }
        @Override public void close() throws IOException { source.close(); }
    }
}
