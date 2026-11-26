package org.openkaryon.karyoforge.languages.packs;

import junit.framework.TestCase;
import org.eclipse.lsp4j.DidChangeTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.DocumentDiagnosticParams;
import org.eclipse.lsp4j.DocumentSymbolParams;
import org.eclipse.lsp4j.FoldingRangeRequestParams;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.TextDocumentItem;
import org.eclipse.lsp4j.VersionedTextDocumentIdentifier;
import org.eclipse.lsp4j.jsonrpc.messages.CancelParams;
import org.eclipse.lsp4j.jsonrpc.messages.Message;
import org.eclipse.lsp4j.jsonrpc.messages.NotificationMessage;
import org.eclipse.lsp4j.jsonrpc.messages.RequestMessage;
import org.eclipse.lsp4j.jsonrpc.messages.ResponseError;
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode;
import org.eclipse.lsp4j.jsonrpc.messages.ResponseMessage;

import java.util.ArrayList;
import java.util.List;

public final class WdlClientFeaturesTest extends TestCase {
    private final List<Message> sent = new ArrayList<>();
    private final WdlClientFeatures.RequestQueue queue = new WdlClientFeatures.RequestQueue(sent::add, this::analyze);
    private int analysisRequest;

    public void testAnalyzesEachVersionBeforeParsingFoldingOrStructure() {
        String uri = "file:///workspace/Workflow.wdl";
        var open = new DidOpenTextDocumentParams(new TextDocumentItem(uri, "wdl", 1, "version 1.1"));
        queue.send(notification("textDocument/didOpen", open));
        var folding = request("1", "textDocument/foldingRange");
        folding.setParams(new FoldingRangeRequestParams(new TextDocumentIdentifier(uri)));
        queue.send(folding);
        assertEquals("analysis-1", ((RequestMessage) sent.get(1)).getId());
        assertEquals(2, sent.size());

        var change = new DidChangeTextDocumentParams(new VersionedTextDocumentIdentifier(uri, 2), List.of());
        queue.send(notification("textDocument/didChange", change));
        queue.completed(response("analysis-1"));
        assertEquals("analysis-2", ((RequestMessage) sent.get(3)).getId());

        queue.completed(response("analysis-2"));
        assertSame(folding, sent.get(4));
        var symbols = request("2", "textDocument/documentSymbol");
        symbols.setParams(new DocumentSymbolParams(new TextDocumentIdentifier(uri)));
        queue.send(symbols);
        queue.completed(response("1"));
        assertSame(symbols, sent.get(5));
        assertEquals(2, analysisRequest);
    }

    private void analyze(String uri) {
        var diagnostic = new DocumentDiagnosticParams();
        diagnostic.setTextDocument(new TextDocumentIdentifier(uri));
        var request = request("analysis-" + ++analysisRequest, "textDocument/diagnostic");
        request.setParams(diagnostic);
        queue.send(request);
    }

    public void testOrdersRequestsAndLetsDocumentUpdatesAndServerRepliesThrough() {
        var hints = request("1", "textDocument/inlayHint");
        var diagnostics = request("2", "textDocument/diagnostic");
        var symbols = request("3", "textDocument/documentSymbol");
        var change = new NotificationMessage();
        change.setMethod("textDocument/didChange");
        var registration = new ResponseMessage();
        registration.setId(1);
        queue.send(hints);
        queue.send(diagnostics);
        queue.send(symbols);
        queue.send(change);
        queue.send(registration);
        queue.completed(response("unrelated"));
        assertEquals(List.of(hints, change, registration), sent);

        var failedHints = response("1");
        failedHints.setError(new ResponseError(ResponseErrorCode.InternalError, "Test error", null));
        queue.completed(failedHints);
        assertEquals(List.of(hints, change, registration, diagnostics), sent);
        queue.completed(response("2"));
        assertEquals(List.of(hints, change, registration, diagnostics, symbols), sent);
    }

    public void testDropsCancelledQueuedRequestAndWaitsForActiveCancellationReply() {
        var active = request("1", "textDocument/codeLens");
        var discarded = request("2", "textDocument/codeLens");
        var diagnostics = request("3", "textDocument/diagnostic");
        queue.send(active);
        queue.send(discarded);
        queue.send(diagnostics);
        var cancelled = queue.send(cancel("2"));
        assertNotNull(cancelled);
        assertEquals("2", cancelled.getId());
        assertEquals(ResponseErrorCode.RequestCancelled.getValue(), cancelled.getError().getCode());

        var cancelActive = cancel("1");
        assertNull(queue.send(cancelActive));
        assertEquals(List.of(active, cancelActive), sent);
        queue.completed(response("1"));
        assertEquals(List.of(active, cancelActive, diagnostics), sent);
    }

    private static RequestMessage request(String id, String method) {
        var request = new RequestMessage();
        request.setId(id);
        request.setMethod(method);
        return request;
    }

    private static ResponseMessage response(String id) {
        var response = new ResponseMessage();
        response.setId(id);
        return response;
    }

    private static NotificationMessage cancel(String id) {
        var params = new CancelParams();
        params.setId(id);
        return notification("$/cancelRequest", params);
    }

    private static NotificationMessage notification(String method, Object params) {
        var notification = new NotificationMessage();
        notification.setMethod(method);
        notification.setParams(params);
        return notification;
    }
}
