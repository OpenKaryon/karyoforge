package org.openkaryon.karyoforge.biology.genome;

import htsjdk.variant.bcf2.BCFDictionary;
import htsjdk.variant.vcf.VCFCodec;
import htsjdk.variant.vcf.VCFHeader;
import htsjdk.variant.vcf.VCFCompoundHeaderLine;
import htsjdk.variant.vcf.VCFSimpleHeaderLine;
import htsjdk.tribble.readers.LineIteratorImpl;
import htsjdk.tribble.readers.SynchronousLineReader;
import htsjdk.tribble.readers.PositionalBufferedStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Keep dictionary metadata but omit unpreviewed samples before vendor header allocation. */
record BcfHeader(BcfPreviewCodec codec, VCFHeader header, BCFDictionary contigs, int sourceSamples) {
    static final int MAX_BYTES = 2 * 1024 * 1024;
    static BcfHeader read(InputStream input, Runnable cancellation) throws IOException {
        cancellation.run();byte[] prefix = exact(input, 9);
        if (prefix[0] != 'B' || prefix[1] != 'C' || prefix[2] != 'F' || prefix[3] != 2 || prefix[4] != 2)
            throw new IOException("Standard BGZF BCF 2.2 is required. Convert legacy BCF explicitly with existing tools.");
        int length = ByteBuffer.wrap(prefix, 5, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
        if (length < 1 || length > MAX_BYTES) throw new IOException("The BCF header exceeds its 2 MiB bound.");
        byte[] original = exact(input, length);
        if (original[length - 1] != 0) throw new IOException("The BCF header must be NUL terminated.");
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(original, 0, length - 1)).toString();
        if (text.indexOf(0) >= 0) throw new IOException("The BCF header contains an internal NUL.");
        var selected = new StringBuilder();int sourceSamples = -1;
        for (String line : text.split("\n", -1)) {
            cancellation.run();if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
            if (line.startsWith("#CHROM\t")) {
                if (sourceSamples != -1) throw new IOException("The BCF header contains repeated sample columns.");
                int columns = 1;for (int index = 0;index < line.length();index++) if (line.charAt(index) == '\t') columns++;
                if (columns < 8 || columns == 9) throw new IOException("The BCF header has invalid sample columns.");
                sourceSamples = Math.max(0, columns - 9);
                String[] fields = line.split("\t", 10 + BcfPreviewFrame.MAX_SAMPLES);
                line = String.join("\t", java.util.Arrays.copyOf(fields, Math.min(fields.length, 9 + BcfPreviewFrame.MAX_SAMPLES)));
            }
            selected.append(line).append('\n');
        }
        if (sourceSamples < 0) throw new IOException("The BCF sample header is missing.");
        byte[] bytes = selected.toString().getBytes(StandardCharsets.UTF_8);
        var raw = (VCFHeader) new VCFCodec().readActualHeader(new LineIteratorImpl(new SynchronousLineReader(new ByteArrayInputStream(bytes))));
        if (raw.getMetaDataInInputOrder().size() > 100_000) throw new IOException("The BCF header exceeds 100,000 metadata entries.");
        for (var line : raw.getMetaDataInInputOrder()) {
            cancellation.run();String index = null;
            if (line instanceof VCFCompoundHeaderLine compound) index = compound.getGenericFieldValue("IDX");
            else if (line instanceof VCFSimpleHeaderLine simple && (line.getKey().equals("contig") || line.getKey().equals("FILTER"))) index = simple.getGenericFieldValue("IDX");
            if (index != null) {
                int value;
                try { value = Integer.parseInt(index); } catch (NumberFormatException invalid) { throw new IOException("The BCF dictionary IDX is not an integer.", invalid); }
                if (value < 0 || value > 100_000) throw new IOException("The BCF dictionary IDX exceeds its 100,000 bound.");
            }
        }
        BCFDictionary contigs = BCFDictionary.forContigs(raw);
        var complete = new ByteArrayOutputStream(bytes.length + 10);
        var names = new java.util.HashSet<String>();
        for (var line : raw.getMetaDataInInputOrder()) {
            if (line instanceof VCFCompoundHeaderLine compound) names.add(compound.getID());
            else if (line instanceof VCFSimpleHeaderLine simple) names.add(simple.getID());
        }
        var aliases = new java.util.LinkedHashMap<String, String>();
        for (String key : new String[]{"AD", "PL"}) if (raw.getFormatHeaderLine(key) != null) {
            String alias = "KF_PREVIEW_" + key;int suffix = 0;
            while (names.contains(alias)) alias = "KF_PREVIEW_" + key + "_" + (++suffix);
            names.add(alias);aliases.put(key, alias);
        }
        var codec = new BcfPreviewCodec(aliases);byte[] aliased = codec.headerBytes(raw);
        ByteBuffer.wrap(prefix, 5, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(aliased.length);
        complete.write(prefix);complete.write(aliased);VCFHeader header;
        try (var source = new PositionalBufferedStream(new ByteArrayInputStream(complete.toByteArray()))) {
            header = (VCFHeader) codec.readHeader(source).getHeaderValue();
        }
        cancellation.run();return new BcfHeader(codec, header, contigs, sourceSamples);
    }
    static byte[] exact(InputStream input, int count) throws IOException {
        byte[] value = input.readNBytes(count);if (value.length != count) throw new IOException("Truncated BCF header or record.");return value;
    }
}
