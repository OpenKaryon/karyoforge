package org.openkaryon.karyoforge.biology.genome;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Retain bounded previews before the vendor codec allocates cohort or vector objects. */
final class BcfPreviewFrame {
    static final int MAX_RECORD = 16 * 1024 * 1024, MAX_SAMPLES = 32, MAX_VALUES = 4096;
    record Frame(byte[] bytes, int reference, int start, int end, int samples, boolean valuesLimited) {}
    private record Type(int start, int data, int count, int code, int width) {}
    private boolean limited;
    private final Runnable cancellation;
    private BcfPreviewFrame(Runnable cancellation) { this.cancellation = cancellation; }

    static Frame prepare(byte[] shared, byte[] individual, int sourceSamples, Runnable cancellation) throws IOException {
        if (shared.length < 24 || (long) shared.length + individual.length > MAX_RECORD)
            throw new IOException("The BCF record exceeds its 16 MiB limit or has invalid lengths.");
        try {
            var fixed = ByteBuffer.wrap(shared).order(ByteOrder.LITTLE_ENDIAN);
            int reference = fixed.getInt(), position = fixed.getInt(), span = fixed.getInt();
            long start = position + 1L, end = start + span - 1L;
            if (reference < 0 || reference > 100_000 || start < 1 || span < 1 || end > Integer.MAX_VALUE)
                throw new IOException("The BCF record has invalid reference coordinates.");
            int info = Short.toUnsignedInt(fixed.getShort(16)), alleles = Short.toUnsignedInt(fixed.getShort(18));
            int samples = fixed.getInt(20) & 0xffffff, formats = shared[23] & 255;
            if (samples != sourceSamples || sourceSamples < 0 || samples == 0 && formats != 0)
                throw new IOException("BCF record sample count differs from its header.");
            if (alleles < 1 || alleles > 4096) throw new IOException("The BCF allele count exceeds its supported bound.");
            var reader = new BcfPreviewFrame(cancellation);int keepSamples = Math.min(samples, MAX_SAMPLES);
            var site = new ByteArrayOutputStream(shared.length);byte[] core = java.util.Arrays.copyOf(shared, 24);
            core[20] = (byte) keepSamples;core[21] = 0;core[22] = 0;site.writeBytes(core);fixed.position(24);
            reader.value(fixed, site, GenomeResult.MAX_NAME_BYTES, true);
            for (int allele = 0;allele < alleles;allele++) reader.value(fixed, site, MAX_RECORD, true);
            reader.value(fixed, site, MAX_VALUES, false);
            for (int field = 0;field < info;field++) { reader.key(fixed, site);reader.value(fixed, site, MAX_VALUES, false); }
            if (fixed.hasRemaining()) throw new IOException("Unexpected trailing BCF shared bytes.");
            var values = ByteBuffer.wrap(individual).order(ByteOrder.LITTLE_ENDIAN);var genotypes = new ByteArrayOutputStream(Math.min(individual.length, 64 * 1024));
            for (int field = 0;field < formats;field++) {
                reader.key(values, genotypes);var type = reader.type(values);long total = (long) type.count() * type.width() * samples;
                reader.require(values, total);int keep = Math.min(type.count(), MAX_VALUES);reader.limited |= keep != type.count();
                descriptor(genotypes, keep, type.code());
                for (int sample = 0;sample < keepSamples;sample++) {
                    reader.cancellation.run();int offset = type.data() + (int) ((long) sample * type.count() * type.width());
                    int retained = keep * type.width();
                    if (type.code() == 7 && keep < type.count()) retained = utf8Prefix(values.array(), offset, keep);
                    genotypes.write(values.array(), offset, retained);
                    for (int pad = retained;pad < keep * type.width();pad++) genotypes.write(0);
                }
                values.position(type.data() + (int) total);
            }
            if (values.hasRemaining()) throw new IOException("Unexpected trailing BCF genotype bytes.");
            byte[] siteBytes = site.toByteArray(), genotypeBytes = genotypes.toByteArray();
            var output = ByteBuffer.allocate(8 + siteBytes.length + genotypeBytes.length).order(ByteOrder.LITTLE_ENDIAN);
            output.putInt(siteBytes.length).putInt(genotypeBytes.length).put(siteBytes).put(genotypeBytes);
            cancellation.run();return new Frame(output.array(), reference, (int) start, (int) end, keepSamples, reader.limited);
        } catch (java.nio.BufferUnderflowException | IndexOutOfBoundsException invalid) {
            throw new IOException("Truncated BCF typed fields.", invalid);
        }
    }
    private void key(ByteBuffer input, ByteArrayOutputStream output) throws IOException {
        var type = type(input);
        if (type.count() != 1 || type.code() < 1 || type.code() > 3) throw new IOException("A scalar integer BCF dictionary key is required.");
        require(input, type.width());int value = integer(input, type.code());
        if (value < 0 || value > 100_000) throw new IOException("The BCF dictionary key exceeds its supported bound.");
        output.write(input.array(), type.start(), input.position() - type.start());
    }
    private void value(ByteBuffer input, ByteArrayOutputStream output, int maximum, boolean text) throws IOException {
        var type = type(input);long size = (long) type.count() * type.width();require(input, size);
        if (text && type.code() != 7 && !(type.code() == 0 && type.count() == 0)) throw new IOException("A BCF identifier or allele must be a string.");
        int keep = Math.min(type.count(), maximum);limited |= keep != type.count();
        if (keep == type.count()) output.write(input.array(), type.start(), input.position() - type.start() + (int) size);
        else {
            if (type.code() == 7) keep = utf8Prefix(input.array(), type.data(), keep);
            descriptor(output, keep, type.code());output.write(input.array(), type.data(), keep * type.width());
        }
        input.position(type.data() + (int) size);
    }
    private Type type(ByteBuffer input) throws IOException {
        cancellation.run();int start = input.position(), prefix = input.get() & 255, count = prefix >>> 4, code = prefix & 15;
        if (count == 15) {
            int extended = input.get() & 255, kind = extended & 15;
            if (extended >>> 4 != 1 || kind < 1 || kind > 3) throw new IOException("Invalid extended BCF vector length.");
            count = integer(input, kind);
        }
        int width = switch (code) { case 0 -> 0;case 1, 7 -> 1;case 2 -> 2;case 3, 5 -> 4;default -> throw new IOException("Unsupported BCF primitive type."); };
        if (count < 0 || count > MAX_RECORD || code == 0 && count != 0) throw new IOException("Invalid BCF vector length.");
        return new Type(start, input.position(), count, code, width);
    }
    private void require(ByteBuffer input, long count) throws IOException {
        cancellation.run();if (count < 0 || count > input.remaining()) throw new IOException("Truncated BCF value vector.");
    }
    private static int integer(ByteBuffer input, int code) { return switch (code) { case 1 -> input.get();case 2 -> input.getShort();default -> input.getInt(); }; }
    private static int utf8Prefix(byte[] bytes, int offset, int limit) {
        int end = limit;while (end > 0 && (bytes[offset + end] & 0xc0) == 0x80) end--;return end;
    }
    private static void descriptor(ByteArrayOutputStream output, int count, int code) {
        if (count < 15) { output.write((count << 4) | code);return; }
        output.write(0xf0 | code);int kind = count <= 127 ? 1 : count <= 32767 ? 2 : 3;
        output.write(0x10 | kind);int width = kind == 1 ? 1 : kind == 2 ? 2 : 4;
        for (int index = 0;index < width;index++) output.write(count >>> (index * 8));
    }
}
