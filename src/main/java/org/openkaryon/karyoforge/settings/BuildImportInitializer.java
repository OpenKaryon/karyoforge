package org.openkaryon.karyoforge.settings;

import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.project.Project;

public interface BuildImportInitializer {
    ExtensionPointName<BuildImportInitializer> EP_NAME =
            ExtensionPointName.create("org.openkaryon.karyoforge.buildImportInitializer");

    void initialize(Project project);
}
