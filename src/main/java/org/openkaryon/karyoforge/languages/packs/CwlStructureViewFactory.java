package org.openkaryon.karyoforge.languages.packs;

import com.intellij.ide.structureView.StructureViewBuilder;
import com.redhat.devtools.lsp4ij.features.documentSymbol.LSPDocumentSymbolStructureViewFactory;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.yaml.psi.YAMLFile;
import org.jetbrains.yaml.structureView.YAMLCustomStructureViewFactory;

public final class CwlStructureViewFactory implements YAMLCustomStructureViewFactory {
    private final PackDocumentMatcher.Cwl matcher = new PackDocumentMatcher.Cwl();
    private final LSPDocumentSymbolStructureViewFactory symbols = new LSPDocumentSymbolStructureViewFactory();

    @Override
    public @Nullable StructureViewBuilder getStructureViewBuilder(@NotNull YAMLFile file) {
        var document = file.getVirtualFile();
        if (document == null || !matcher.match(document, file.getProject())) return null;
        return symbols.getStructureViewBuilder(file);
    }
}
