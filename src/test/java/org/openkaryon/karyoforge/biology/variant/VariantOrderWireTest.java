package org.openkaryon.karyoforge.biology.variant;
import org.junit.Test;
import java.io.*;
import java.nio.file.Path;
import java.util.*;
import static org.junit.Assert.*;

public final class VariantOrderWireTest {
    private VariantWire.Request request(VariantWire.Operation operation) {
        var cache = UUID.randomUUID();var selected = new VariantSelection.Handle(cache, UUID.randomUUID(), 20, 10, "POS > 3");var order = new VariantOrder.Handle(selected, UUID.randomUUID(), 1, false);boolean sort = operation == VariantWire.Operation.SORT;
        return new VariantWire.Request(new VariantWire.Context(UUID.randomUUID(), operation, cache), Path.of(System.getProperty("java.io.tmpdir"), "literal ;$() source.vcf"), new VariantCache.Handle(Path.of(System.getProperty("java.io.tmpdir"), "variants-" + UUID.randomUUID()), cache.toString()), null, sort ? 0 : 5, sort ? 0 : 3, sort ? new int[0] : new int[]{2, 0}, null, sort ? 65536 : 0, sort || VariantWire.filtered(operation) ? selected : null, sort ? 1 : -1, sort, VariantWire.ordered(operation) ? order : null);
    }
    private byte[] response(VariantWire.Request request, VariantWire.Reply reply) throws Exception {var bytes = new ByteArrayOutputStream();new VariantWire.Events(bytes, request.context()).reply(reply);return bytes.toByteArray();}
    private VariantWire.Reply read(VariantWire.Request request, byte[] bytes) throws Exception {return VariantWire.reply(new ByteArrayInputStream(bytes), request, (a,b) -> {});}
    private static VariantRuntime.Row row(int index) {return new VariantRuntime.Row(index, List.of(new VariantRuntime.Cell("é🙂", true), new VariantRuntime.Cell(null, false)), "note", false);}
    @Test public void sortOrderedAndBeforeRequestsRoundTripEveryNewFieldAndRejectAllTruncations() throws Exception {
        for (var op : List.of(VariantWire.Operation.SORT, VariantWire.Operation.ORDER_PAGE, VariantWire.Operation.ORDER_BEFORE, VariantWire.Operation.FILTER_BEFORE)) {
            var request = request(op);var bytes = new ByteArrayOutputStream();VariantWire.request(bytes, request);byte[] encoded = bytes.toByteArray();var decoded = VariantWire.request(new ByteArrayInputStream(encoded));assertEquals(request.context(), decoded.context());assertEquals(request.selection(), decoded.selection());assertEquals(request.order(), decoded.order());assertEquals(request.sortColumn(), decoded.sortColumn());assertEquals(request.ascending(), decoded.ascending());assertEquals(request.writeBudget(), decoded.writeBudget());assertEquals(request.first(), decoded.first());assertEquals(request.rows(), decoded.rows());assertArrayEquals(request.columns(), decoded.columns());
            for (int length = 0; length < encoded.length; length++) {byte[] truncated = Arrays.copyOf(encoded, length);assertThrows(IOException.class, () -> VariantWire.request(new ByteArrayInputStream(truncated)));}assertThrows(IOException.class, () -> VariantWire.request(new ByteArrayInputStream(Arrays.copyOf(encoded, encoded.length + 1))));
            byte[] invalidFlag = encoded.clone();invalidFlag[invalidFlag.length - (op == VariantWire.Operation.SORT ? 9 : 1)] = 2;if (op != VariantWire.Operation.FILTER_BEFORE) assertThrows(IOException.class, () -> VariantWire.request(new ByteArrayInputStream(invalidFlag)));
        }
    }
    @Test public void sortRepliesAreBoundToExactParentRequestColumnAndDirection() throws Exception {
        var request = request(VariantWire.Operation.SORT);var handle = new VariantOrder.Handle(request.selection(), request.context().request(), request.sortColumn(), request.ascending());assertEquals(handle, read(request, response(request, new VariantWire.Reply(null, null, null, null, handle, null))).order());
        for (var wrong : List.of(new VariantOrder.Handle(handle.selection(), UUID.randomUUID(), 1, true), new VariantOrder.Handle(handle.selection(), handle.id(), 2, true), new VariantOrder.Handle(handle.selection(), handle.id(), 1, false), new VariantOrder.Handle(new VariantSelection.Handle(handle.selection().cache(), UUID.randomUUID(), 20, 10, "POS > 3"), handle.id(), 1, true))) assertThrows(IOException.class, () -> read(request, response(request, new VariantWire.Reply(null, null, null, null, wrong, null))));
    }
    @Test public void orderedRowsMayBeNonMonotonicButCannotRepeatAndStayBoundToTheirView() throws Exception {
        for (var op : List.of(VariantWire.Operation.ORDER_PAGE, VariantWire.Operation.ORDER_BEFORE)) {
            var request = request(op);boolean before = VariantWire.before(op);var page = new VariantRuntime.OrderedPage(request.order(), before ? 3 : 5, before ? 5 : 7, request.columns(), List.of(row(19), row(1)));byte[] bytes = response(request, new VariantWire.Reply(null, null, null, null, null, page));assertEquals(page.rows(), read(request, bytes).orderedPage().rows());
            for (int length = 0; length < bytes.length; length++) {byte[] truncated = Arrays.copyOf(bytes, length);assertThrows(IOException.class, () -> read(request, truncated));}assertThrows(IOException.class, () -> read(request, Arrays.copyOf(bytes, bytes.length + 1)));
            var wrongRange = new VariantRuntime.OrderedPage(request.order(), before ? 2 : 4, before ? 4 : 6, request.columns(), page.rows());assertThrows(IOException.class, () -> read(request, response(request, new VariantWire.Reply(null, null, null, null, null, wrongRange))));
            var wrongOwner = new VariantRuntime.OrderedPage(new VariantOrder.Handle(request.order().selection(), UUID.randomUUID(), 1, false), page.first(), page.next(), page.columns(), page.rows());assertThrows(IOException.class, () -> read(request, response(request, new VariantWire.Reply(null, null, null, null, null, wrongOwner))));
            assertThrows(IllegalArgumentException.class, () -> new VariantRuntime.OrderedPage(request.order(), 0, 2, request.columns(), List.of(row(1), row(1))));assertThrows(IllegalArgumentException.class, () -> new VariantRuntime.FilteredPage(request.order().selection(), 0, 2, request.columns(), page.rows()));
        }
    }
    @Test public void filteredBeforeRepliesUseExactEndOrdinalsAndKeepAscendingSourceRows() throws Exception {
        var request = request(VariantWire.Operation.FILTER_BEFORE);var page = new VariantRuntime.FilteredPage(request.selection(), 3, 5, request.columns(), List.of(row(1), row(19)));assertEquals(page.rows(), read(request, response(request, new VariantWire.Reply(null, null, null, page))).filteredPage().rows());
        var wrong = new VariantRuntime.FilteredPage(request.selection(), 4, 6, request.columns(), page.rows());assertThrows(IOException.class, () -> read(request, response(request, new VariantWire.Reply(null, null, null, wrong))));
    }
    @Test public void requestShapeRejectsMixedForeignOrIgnoredOrderFields() {
        var request = request(VariantWire.Operation.SORT);assertThrows(IllegalArgumentException.class, () -> new VariantWire.Request(request.context(), request.source(), request.handle(), null, 1, 0, new int[0], null, 1, request.selection(), 1, true, null));
        assertThrows(IllegalArgumentException.class, () -> new VariantWire.Request(request.context(), request.source(), request.handle(), null, 0, 0, new int[0], null, 0, request.selection(), 1, true, null));assertThrows(IllegalArgumentException.class, () -> new VariantWire.Request(request.context(), request.source(), request.handle(), null, 0, 0, new int[0], null, 1, request.selection(), -1, true, null));
        var page = request(VariantWire.Operation.ORDER_PAGE);assertThrows(IllegalArgumentException.class, () -> new VariantWire.Request(page.context(), page.source(), page.handle(), null, 0, 1, new int[]{0}, null, 0, null, 1, true, page.order()));
    }
}
