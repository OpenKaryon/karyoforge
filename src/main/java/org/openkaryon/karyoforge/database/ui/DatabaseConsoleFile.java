package org.openkaryon.karyoforge.database.ui;

import com.intellij.testFramework.LightVirtualFile;
import org.jetbrains.annotations.NotNull;
import org.openkaryon.karyoforge.database.sql.DatabaseSqlFileType;

/** Keeps a native SQL document and its connection selection independent. */
final class DatabaseConsoleFile extends LightVirtualFile {
    private volatile Binding binding;

    DatabaseConsoleFile(String sourceId, String sourceName, String sql) {
        super(sourceName + " Console.sql", DatabaseSqlFileType.INSTANCE, sql);
        binding = new Binding(sourceId, sourceName);
    }

    Binding binding() { return binding; }

    void bind(DatabaseSources.Profile profile) {
        binding = new Binding(profile.id(), profile.source().name());
    }

    @Override public @NotNull String getPresentableName() { return binding.name() + " Console.sql"; }

    record Binding(String sourceId, String name) {}
}
