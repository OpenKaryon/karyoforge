package org.openkaryon.karyoforge.biology.variant;

import com.intellij.openapi.application.PathManager;
import java.io.IOException;
import java.nio.file.Path;

/** Each editor backend is an owned, independently disposable source snapshot. */
interface VariantEditorBackend extends AutoCloseable {
    @FunctionalInterface interface Opener {VariantEditorBackend open(Path source, VariantRuntime.Progress progress, Runnable cancellation) throws IOException;}
    VariantRuntime.Summary summary();
    VariantSelection.Handle select(String expression, Runnable cancellation) throws IOException, VariantFilter.SyntaxError;
    VariantRuntime.FilteredPage page(VariantSelection.Handle selection, int first, int[] columns, Runnable cancellation) throws IOException;
    void release(VariantSelection.Handle selection) throws IOException;
    @Override void close();
    static VariantEditorBackend open(Path source, VariantRuntime.Progress progress, Runnable cancellation) throws IOException {
        var session = VariantRuntime.open(source, Path.of(PathManager.getSystemPath(), "karyoforge", "variant-cache"), progress, cancellation);
        return new VariantEditorBackend() {
            @Override public VariantRuntime.Summary summary() {return session.summary();}
            @Override public VariantSelection.Handle select(String expression, Runnable check) throws IOException, VariantFilter.SyntaxError {return session.select(expression, check);}
            @Override public VariantRuntime.FilteredPage page(VariantSelection.Handle selection, int first, int[] columns, Runnable check) throws IOException {return session.page(selection, first, 100, columns, check);}
            @Override public void release(VariantSelection.Handle selection) throws IOException {session.release(selection, () -> {});}
            @Override public void close() {session.close();}
        };
    }
}
