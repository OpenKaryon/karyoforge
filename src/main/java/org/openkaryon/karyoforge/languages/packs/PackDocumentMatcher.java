package org.openkaryon.karyoforge.languages.packs;

import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.redhat.devtools.lsp4ij.AbstractDocumentMatcher;
import org.jetbrains.annotations.NotNull;

public abstract class PackDocumentMatcher extends AbstractDocumentMatcher {
    private final LanguagePack pack;

    protected PackDocumentMatcher(LanguagePack pack) {
        this.pack = pack;
    }

    @Override
    public boolean match(@NotNull VirtualFile file, @NotNull Project project) {
        return pack.accepts(file) && LanguagePackSettings.getInstance().profile(pack).isConfigured()
                && TrustedProjects.isProjectTrusted(project);
    }

    public static final class Php extends PackDocumentMatcher {
        public Php() {
            super(LanguagePack.PHP);
        }
    }

    public static final class Fortran extends PackDocumentMatcher {
        public Fortran() {
            super(LanguagePack.FORTRAN);
        }
    }

    public static final class Haskell extends PackDocumentMatcher {
        public Haskell() {
            super(LanguagePack.HASKELL);
        }
    }

    public static final class Julia extends PackDocumentMatcher {
        public Julia() {
            super(LanguagePack.JULIA);
        }
    }

    public static final class Cwl extends PackDocumentMatcher {
        public Cwl() {
            super(LanguagePack.CWL);
        }
    }

    public static final class Wdl extends PackDocumentMatcher {
        public Wdl() {
            super(LanguagePack.WDL);
        }
    }

    public static final class M68k extends PackDocumentMatcher {
        public M68k() {
            super(LanguagePack.M68K);
        }
    }

    public static final class Makefile extends PackDocumentMatcher {
        public Makefile() {
            super(LanguagePack.MAKEFILE);
        }
    }

    public static final class CSharp extends PackDocumentMatcher {
        public CSharp() {
            super(LanguagePack.CSHARP);
        }
    }

    public static final class CCpp extends PackDocumentMatcher {
        public CCpp() {
            super(LanguagePack.C_CPP);
        }
    }

    public static final class Rust extends PackDocumentMatcher {
        public Rust() {
            super(LanguagePack.RUST);
        }
    }

    public static final class Go extends PackDocumentMatcher {
        public Go() {
            super(LanguagePack.GO);
        }
    }
}
