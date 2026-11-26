package org.openkaryon.karyoforge.languages.nextflow;

import com.intellij.lang.Language;

public final class NextflowLanguage extends Language {
    public static final NextflowLanguage INSTANCE = new NextflowLanguage();

    private NextflowLanguage() {
        super("KaryoForgeNextflow");
    }
}
