package org.openkaryon.karyoforge.languages.nextflow;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.project.Project;
import com.intellij.util.execution.ParametersListUtil;
import com.redhat.devtools.lsp4ij.LanguageServerFactory;
import com.redhat.devtools.lsp4ij.ServerStatus;
import com.redhat.devtools.lsp4ij.client.LanguageClientImpl;
import com.redhat.devtools.lsp4ij.server.OSProcessStreamConnectionProvider;
import com.redhat.devtools.lsp4ij.server.StreamConnectionProvider;
import org.jetbrains.annotations.NotNull;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

public final class NextflowServerFactory implements LanguageServerFactory {
    public static final String ID = "org.openkaryon.karyoforge.nextflow";

    @Override
    public @NotNull StreamConnectionProvider createConnectionProvider(@NotNull Project project) {
        var arguments = ParametersListUtil.parse(NextflowServerSettings.getInstance().command());
        if (arguments.isEmpty() || arguments.getFirst().isBlank()) {
            throw new IllegalStateException("Set a language server command in Settings > Tools > KaryoForge > Nextflow.");
        }
        if (!TrustedProjects.isProjectTrusted(project)) {
            throw new IllegalStateException("Trust this project before starting the Nextflow language server.");
        }

        var command = new GeneralCommandLine(arguments).withCharset(StandardCharsets.UTF_8);
        if (project.getBasePath() != null) command.withWorkDirectory(project.getBasePath());
        return new OSProcessStreamConnectionProvider(command);
    }

    @Override
    public @NotNull LanguageClientImpl createLanguageClient(@NotNull Project project) {
        return new LanguageClientImpl(project) {
            @Override
            public void handleServerStatusChanged(@NotNull ServerStatus status) {
                super.handleServerStatusChanged(status);
                if (status == ServerStatus.started) triggerChangeConfiguration();
            }

            @Override
            protected Object createSettings() {
                // The verified server initializes workspace analysis after a non-default configuration arrives.
                return Map.of("nextflow", Map.of("files", Map.of("exclude", List.of("**/.git/**", "**/work/**"))));
            }
        };
    }
}
