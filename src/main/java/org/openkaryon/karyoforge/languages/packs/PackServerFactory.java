package org.openkaryon.karyoforge.languages.packs;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.redhat.devtools.lsp4ij.LanguageServerEnablementSupport;
import com.redhat.devtools.lsp4ij.LanguageServerFactory;
import com.redhat.devtools.lsp4ij.ServerStatus;
import com.redhat.devtools.lsp4ij.client.LanguageClientImpl;
import com.redhat.devtools.lsp4ij.client.features.LSPClientFeatures;
import com.redhat.devtools.lsp4ij.server.OSProcessStreamConnectionProvider;
import com.redhat.devtools.lsp4ij.server.StreamConnectionProvider;
import org.jetbrains.annotations.NotNull;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

public abstract class PackServerFactory implements LanguageServerFactory, LanguageServerEnablementSupport {
    private final LanguagePack pack;

    protected PackServerFactory(LanguagePack pack) {
        this.pack = pack;
    }

    @Override
    public boolean isEnabled(@NotNull Project project) {
        return LanguagePackSettings.getInstance().profile(pack).isConfigured();
    }

    @Override
    public void setEnabled(boolean enabled, Project project) {
        LanguagePackSettings.getInstance().setEnabled(pack, enabled);
    }

    @Override
    public @NotNull StreamConnectionProvider createConnectionProvider(@NotNull Project project) {
        if (!TrustedProjects.isProjectTrusted(project)) {
            throw new IllegalStateException("Trust this project before starting a language server.");
        }
        var profile = LanguagePackSettings.getInstance().profile(pack);
        if (!profile.isConfigured()) {
            throw new IllegalStateException("Enable the " + pack + " server in Settings > Tools > KaryoForge > Language Servers.");
        }
        profile.validate();

        var command = new GeneralCommandLine(profile.executable)
                .withParameters(profile.arguments)
                .withEnvironment(profile.environment)
                .withCharset(StandardCharsets.UTF_8);
        if (project.getBasePath() != null) command.withWorkDirectory(project.getBasePath());
        var initialization = LanguagePackSettings.parseObject(profile.initializationOptions, "Initialization options");
        if (!profile.serverWorkspaceRoot.isEmpty()) {
            if (project.getBasePath() == null) {
                throw new IllegalStateException("Open a local workspace before starting a mapped language server.");
            }
            var mapper = new WorkspaceUriMapper(Path.of(project.getBasePath()), profile.serverWorkspaceRoot);
            return new MappedPackConnection(command, mapper, initialization);
        }
        return new OSProcessStreamConnectionProvider(command) {
            @Override
            public Object getInitializationOptions(VirtualFile rootUri) {
                return initialization;
            }
        };
    }

    @Override
    public @NotNull LanguageClientImpl createLanguageClient(@NotNull Project project) {
        var settings = LanguagePackSettings.parseObject(
                LanguagePackSettings.getInstance().profile(pack).serverSettings, "Server settings");
        return new LanguageClientImpl(project) {
            @Override
            protected Object createSettings() {
                return settings;
            }

            @Override
            public void handleServerStatusChanged(@NotNull ServerStatus status) {
                super.handleServerStatusChanged(status);
                if (status == ServerStatus.started && settings != null) triggerChangeConfiguration();
            }
        };
    }

    public static final class Php extends PackServerFactory {
        public Php() {
            super(LanguagePack.PHP);
        }
    }

    public static final class Fortran extends PackServerFactory {
        public Fortran() {
            super(LanguagePack.FORTRAN);
        }
    }

    public static final class Haskell extends PackServerFactory {
        public Haskell() {
            super(LanguagePack.HASKELL);
        }
    }

    public static final class Julia extends PackServerFactory {
        public Julia() {
            super(LanguagePack.JULIA);
        }
    }

    public static final class Cwl extends PackServerFactory {
        public Cwl() {
            super(LanguagePack.CWL);
        }
    }

    public static final class Wdl extends PackServerFactory {
        public Wdl() {
            super(LanguagePack.WDL);
        }

        @Override
        public @NotNull LSPClientFeatures createClientFeatures() {
            return new WdlClientFeatures();
        }
    }

    public static final class M68k extends PackServerFactory {
        public M68k() {
            super(LanguagePack.M68K);
        }
    }

    public static final class Makefile extends PackServerFactory {
        public Makefile() {
            super(LanguagePack.MAKEFILE);
        }
    }

    public static final class CSharp extends PackServerFactory {
        public CSharp() {
            super(LanguagePack.CSHARP);
        }
    }

    public static final class CCpp extends PackServerFactory {
        public CCpp() {
            super(LanguagePack.C_CPP);
        }
    }

    public static final class Rust extends PackServerFactory {
        public Rust() {
            super(LanguagePack.RUST);
        }
    }

    public static final class Go extends PackServerFactory {
        public Go() {
            super(LanguagePack.GO);
        }
    }
}
