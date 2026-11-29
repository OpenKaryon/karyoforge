package org.openkaryon.karyoforge.biology.variant;

import org.junit.Test;
import java.io.*;
import java.nio.file.Path;
import java.util.*;
import static org.junit.Assert.*;

public final class VariantDetailsWireTest {
    static VariantWire.Request request() {var base = VariantExportWireTest.request(VariantWire.Operation.EXPORT_VCF, false, new int[0]);return new VariantWire.Request(new VariantWire.Context(UUID.randomUUID(), VariantWire.Operation.DETAILS, base.context().cache()), base.source(), base.handle(), null, 0, 0, new int[0], null, 0, null, -1, false, null, new VariantDetails.Query(204, 64));}
    static VariantDetails.Page page(VariantWire.Request request) {return new VariantDetails.Page(request.detail(), 300, 400, 128, "MANE transcript 2 of 3", false, List.of(new VariantDetails.Field(70, "é🙂\n<html>literal", true)));}
    static byte[] response(VariantWire.Request request, VariantDetails.Page page) throws Exception {var out = new ByteArrayOutputStream();new VariantWire.Events(out, request.context()).reply(new VariantWire.Reply(null, null, null, null, null, null, null, page));return out.toByteArray();}
    static VariantDetails.Page decode(byte[] bytes, VariantWire.Request expected) throws Exception {return VariantWire.reply(new ByteArrayInputStream(bytes), expected, (a,b) -> {}).details();}
    @Test public void typedDetailsRoundTripWithoutAcceptingUnrelatedRequestFields() throws Exception {
        var expected = request();var actual = VariantWire.request(new ByteArrayInputStream(VariantExportWireTest.encode(expected)));assertEquals(expected.context(), actual.context());assertEquals(expected.detail(), actual.detail());assertEquals(page(expected), decode(response(expected, page(expected)), expected));
        assertThrows(IllegalArgumentException.class, () -> new VariantWire.Request(expected.context(), expected.source(), expected.handle(), null, 1, 0, new int[0], null, 0, null, -1, false, null, expected.detail()));
        assertThrows(IllegalArgumentException.class, () -> new VariantWire.Request(expected.context(), expected.source(), expected.handle(), null, 0, 0, new int[0]));
        assertThrows(IllegalArgumentException.class, () -> new VariantWire.Request(new VariantWire.Context(UUID.randomUUID(), VariantWire.Operation.DESCRIBE, expected.context().cache()), expected.source(), expected.handle(), null, 0, 0, new int[0], null, 0, null, -1, false, null, expected.detail()));
    }
    @Test public void everyTruncationAndTrailingDataAreRejectedForRequestsAndReplies() throws Exception {
        var request = request();byte[] input = VariantExportWireTest.encode(request), output = response(request, page(request));
        for (int cut = 0; cut < input.length; cut++) {byte[] part = Arrays.copyOf(input, cut);assertThrows(IOException.class, () -> VariantWire.request(new ByteArrayInputStream(part)));}
        for (int cut = 0; cut < output.length; cut++) {byte[] part = Arrays.copyOf(output, cut);assertThrows(IOException.class, () -> decode(part, request));}
        assertThrows(IOException.class, () -> decode(Arrays.copyOf(output, output.length + 1), request));assertThrows(IOException.class, () -> VariantWire.request(new ByteArrayInputStream(Arrays.copyOf(input, input.length + 1))));
    }
    @Test public void sourceRowCursorContextAndStrictBooleanAreBoundBeforeAdoption() throws Exception {
        var request = request();var valid = page(request);for (var query : List.of(new VariantDetails.Query(203, 64), new VariantDetails.Query(204, 65))) {
            var wrong = new VariantDetails.Page(query, 300, 400, 128, valid.note(), false, valid.fields());assertThrows(IOException.class, () -> decode(response(request, wrong), request));
        }
        assertThrows(IOException.class, () -> decode(response(request, valid), request()));byte[] malformed = response(request, valid);malformed[malformed.length - 1] = 2;assertThrows(IOException.class, () -> decode(malformed, request));
    }
    @Test public void wrongResultTagsAndMutatedPageRangesCannotBecomeDetails() throws Exception {
        var request = request();byte[] bytes = response(request, page(request));bytes[39] = 1;assertThrows(IOException.class, () -> decode(bytes, request));byte[] invalid = response(request, page(request));java.nio.ByteBuffer.wrap(invalid).putInt(56, 64);assertThrows(IOException.class, () -> decode(invalid, request));
    }
}
