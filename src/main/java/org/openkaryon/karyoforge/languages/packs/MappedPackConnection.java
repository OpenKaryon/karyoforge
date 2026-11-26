package org.openkaryon.karyoforge.languages.packs;

import com.google.gson.JsonObject;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.openapi.vfs.VirtualFile;
import com.redhat.devtools.lsp4ij.server.CannotStartProcessException;
import com.redhat.devtools.lsp4ij.server.OSProcessStreamConnectionProvider;

import java.io.InputStream;
import java.io.OutputStream;

final class MappedPackConnection extends OSProcessStreamConnectionProvider {
    private final WorkspaceUriMapper mapper;
    private final JsonObject initialization;
    private InputStream input;
    private OutputStream output;

    MappedPackConnection(GeneralCommandLine command, WorkspaceUriMapper mapper, JsonObject initialization) {
        super(command);
        this.mapper = mapper;
        this.initialization = initialization;
    }

    @Override
    public void start() throws CannotStartProcessException {
        super.start();
        input = new MappedLspFrames.ServerInput(super.getInputStream(), mapper);
        output = new MappedLspFrames.ClientOutput(super.getOutputStream(), mapper);
    }

    @Override
    public InputStream getInputStream() {
        return input;
    }

    @Override
    public OutputStream getOutputStream() {
        return output;
    }

    @Override
    public Object getInitializationOptions(VirtualFile rootUri) {
        return initialization;
    }
}
