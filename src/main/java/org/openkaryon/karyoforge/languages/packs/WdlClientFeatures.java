package org.openkaryon.karyoforge.languages.packs;

import com.redhat.devtools.lsp4ij.client.features.LSPClientFeatures;
import com.redhat.devtools.lsp4ij.server.DefaultLauncherBuilder;
import org.eclipse.lsp4j.DidChangeTextDocumentParams;
import org.eclipse.lsp4j.DidCloseTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.DocumentDiagnosticParams;
import org.eclipse.lsp4j.DocumentSymbolParams;
import org.eclipse.lsp4j.FoldingRangeRequestParams;
import org.eclipse.lsp4j.SignatureHelpParams;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.jsonrpc.Launcher;
import org.eclipse.lsp4j.jsonrpc.MessageConsumer;
import org.eclipse.lsp4j.jsonrpc.RemoteEndpoint;
import org.eclipse.lsp4j.jsonrpc.messages.CancelParams;
import org.eclipse.lsp4j.jsonrpc.messages.Message;
import org.eclipse.lsp4j.jsonrpc.messages.NotificationMessage;
import org.eclipse.lsp4j.jsonrpc.messages.RequestMessage;
import org.eclipse.lsp4j.jsonrpc.messages.ResponseError;
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode;
import org.eclipse.lsp4j.jsonrpc.messages.ResponseMessage;
import org.eclipse.lsp4j.services.LanguageServer;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.function.Consumer;

final class WdlClientFeatures extends LSPClientFeatures {
    @Override
    public <S extends LanguageServer> Launcher.Builder<S> createLauncherBuilder() {
        return new DefaultLauncherBuilder<S>(this) {
            private RequestQueue requests;
            private MessageConsumer client;
            private RemoteEndpoint remoteEndpoint;

            @Override
            protected MessageConsumer wrapMessageConsumer(MessageConsumer consumer) {
                var wrapped = super.wrapMessageConsumer(consumer);
                if (consumer instanceof RemoteEndpoint endpoint) {
                    remoteEndpoint = endpoint;
                    client = wrapped;
                    return message -> {
                        try {
                            if (message instanceof ResponseMessage response) requests.completed(response);
                        } finally {
                            wrapped.consume(message);
                        }
                    };
                }
                requests = new RequestQueue(wrapped, uri -> {
                    var params = new DocumentDiagnosticParams();
                    params.setTextDocument(new TextDocumentIdentifier(uri));
                    remoteEndpoint.request("textDocument/diagnostic", params);
                });
                return message -> {
                    var cancelled = requests.send(message);
                    if (cancelled != null) client.consume(cancelled);
                };
            }
        };
    }

    // Sprocket 0.34.1 can stop draining replies when concurrent requests fill its CPU-sized queue.
    // Wait for each response while keeping document updates and server callbacks flowing.
    static final class RequestQueue {
        private final MessageConsumer server;
        private final Consumer<String> analyzeDocument;
        private final LinkedHashMap<String, RequestMessage> waiting = new LinkedHashMap<>();
        private final Set<String> pendingAnalysis = new HashSet<>();
        private String activeId;
        private boolean sendingAnalysis;

        RequestQueue(MessageConsumer server, Consumer<String> analyzeDocument) {
            this.server = server;
            this.analyzeDocument = analyzeDocument;
        }

        synchronized ResponseMessage send(Message message) {
            if (message instanceof RequestMessage request) {
                if (sendingAnalysis) {
                    forward(request);
                } else {
                    waiting.put(request.getId(), request);
                    sendNextRequest();
                }
                return null;
            }
            if (message instanceof NotificationMessage notification) {
                if ("$/cancelRequest".equals(notification.getMethod())
                        && notification.getParams() instanceof CancelParams cancellation) {
                    var queued = waiting.remove(cancellation.getId());
                    if (queued != null) {
                        var reply = new ResponseMessage();
                        reply.setRawId(queued.getRawId());
                        reply.setError(new ResponseError(ResponseErrorCode.RequestCancelled, "Request cancelled", null));
                        return reply;
                    }
                }
                switch (notification.getParams()) {
                    case DidOpenTextDocumentParams opened -> pendingAnalysis.add(opened.getTextDocument().getUri());
                    case DidChangeTextDocumentParams changed -> pendingAnalysis.add(changed.getTextDocument().getUri());
                    case DidCloseTextDocumentParams closed -> pendingAnalysis.remove(closed.getTextDocument().getUri());
                    case null, default -> { }
                }
            }
            server.consume(message);
            return null;
        }

        synchronized void completed(ResponseMessage response) {
            if (activeId == null || !activeId.equals(response.getId())) return;
            activeId = null;
            sendNextRequest();
        }

        private void sendNextRequest() {
            if (activeId != null || waiting.isEmpty()) return;
            var next = waiting.firstEntry().getValue();
            // Sprocket 0.34.1 can lose import dependencies if a parse-only request reaches
            // freshly opened or changed text before analysis has inspected that version.
            var uri = switch (next.getParams()) {
                case FoldingRangeRequestParams folding -> folding.getTextDocument().getUri();
                case DocumentSymbolParams symbols -> symbols.getTextDocument().getUri();
                case SignatureHelpParams signature -> signature.getTextDocument().getUri();
                case null, default -> null;
            };
            if (pendingAnalysis.remove(uri)) {
                sendingAnalysis = true;
                try {
                    analyzeDocument.accept(uri);
                } finally {
                    sendingAnalysis = false;
                }
                if (activeId != null) return;
            }
            waiting.remove(next.getId());
            forward(next);
        }

        private void forward(RequestMessage request) {
            server.consume(request);
            activeId = request.getId();
            if (request.getParams() instanceof DocumentDiagnosticParams diagnostic) {
                pendingAnalysis.remove(diagnostic.getTextDocument().getUri());
            }
        }
    }
}
