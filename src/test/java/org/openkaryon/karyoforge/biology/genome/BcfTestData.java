package org.openkaryon.karyoforge.biology.genome;

import org.openkaryon.karyoforge.data.preview.IndexedBgzfInput;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

final class BcfTestData {
    private BcfTestData() {}
    static byte[] resource(String name) throws IOException {
        try(var input=BcfTestData.class.getResourceAsStream("/genome/bcf/"+name)) {
            if(input==null)throw new IOException(name);return input.readAllBytes();
        }
    }
    static Path fixture(Path directory,String name,boolean alias) throws IOException {
        Path source=directory.resolve("owned source.bcf");Files.write(source,resource(name+".bcf"));
        Path index=alias?directory.resolve("owned source.csi"):Path.of(source+".csi");
        Files.write(index,resource(name+".bcf.csi"));Files.setLastModifiedTime(index,Files.getLastModifiedTime(source));return source;
    }
    record Record(BcfHeader header,byte[] shared,byte[] individual) {
        BcfPreviewFrame.Frame preview() throws IOException {return BcfPreviewFrame.prepare(shared,individual,header.sourceSamples(),()->{});}
        htsjdk.variant.variantcontext.VariantContext decoded() throws IOException {
            try(var input=new htsjdk.tribble.readers.PositionalBufferedStream(new java.io.ByteArrayInputStream(preview().bytes()))) {return header.codec().decode(input);}
        }
    }
    static Record first(Path source) throws IOException {
        try(var input=new IndexedBgzfInput(source,0,BcfLocusReader.MAX_DATA_BYTES,()->{})) {
            var header=BcfHeader.read(input,()->{});var sizes=ByteBuffer.wrap(BcfHeader.exact(input,8)).order(ByteOrder.LITTLE_ENDIAN);
            return new Record(header,BcfHeader.exact(input,sizes.getInt()),BcfHeader.exact(input,sizes.getInt()));
        }
    }
}
