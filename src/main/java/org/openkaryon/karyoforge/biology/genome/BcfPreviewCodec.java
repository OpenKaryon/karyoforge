package org.openkaryon.karyoforge.biology.genome;

import htsjdk.variant.bcf2.BCF2Codec;
import htsjdk.variant.vcf.VCFHeader;
import htsjdk.variant.vcf.VCFCompoundHeaderLine;
import htsjdk.variant.vcf.VCFSimpleHeaderLine;
import htsjdk.variant.vcf.VCFHeaderLine;
import java.util.Map;

/** Keep nullable AD/PL vectors out of the vendor's lossy reserved int[] setters. */
final class BcfPreviewCodec extends BCF2Codec {
    private final Map<String, String> fields;
    BcfPreviewCodec(Map<String, String> fields) { this.fields = Map.copyOf(fields); }
    byte[] headerBytes(VCFHeader source) {
        var text = new StringBuilder();
        for (var line : source.getMetaDataInInputOrder()) {
            String name = null;Map<String, String> attributes = null;
            if (line instanceof VCFCompoundHeaderLine compound) { name = compound.getID();attributes = compound.getGenericFields(); }
            else if (line instanceof VCFSimpleHeaderLine simple && line.getKey().equals("FILTER")) { name = simple.getID();attributes = simple.getGenericFields(); }
            if (name != null && fields.containsKey(name)) {
                var aliased = new java.util.LinkedHashMap<>(attributes);aliased.put("ID", fields.get(name));
                text.append("##").append(line.getKey()).append('=').append(VCFHeaderLine.toStringEncoding(aliased)).append('\n');
            } else text.append("##").append(line).append('\n');
        }
        text.append("#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO");
        if (source.getNGenotypeSamples() > 0) text.append("\tFORMAT\t").append(String.join("\t", source.getGenotypeSamples()));
        text.append('\n').append('\0');return text.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }
    VCFHeader encoderHeader(VCFHeader source) { return source; }
    String restore(String row) {
        String[] columns = row.split("\t", -1);
        for (int column = 6;column <= 8 && column < columns.length;column++) {
            String separator = column == 8 ? ":" : ";";String[] tokens = columns[column].split(separator, -1);var restored = new StringBuilder();
            for (int index = 0;index < tokens.length;index++) {
                String token = tokens[index];int equal = column == 7 ? token.indexOf('=') : -1;
                String key = equal < 0 ? token : token.substring(0, equal), suffix = equal < 0 ? "" : token.substring(equal);
                for (var field : fields.entrySet()) {
                    if (key.equals(field.getValue())) { key = field.getKey();break; }
                }
                if (key.isEmpty()) break;
                if (!restored.isEmpty()) restored.append(separator);restored.append(key).append(suffix);
            }
            columns[column] = restored.toString();
        }
        return String.join("\t", columns);
    }
}
