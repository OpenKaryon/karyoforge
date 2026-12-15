package org.openkaryon.karyoforge.settings;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.startup.ProjectActivity;
import kotlin.Unit;
import kotlin.coroutines.Continuation;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class RunDefaultsStartup implements ProjectActivity {
    @Override
    public @Nullable Object execute(@NotNull Project project, @NotNull Continuation<? super Unit> continuation) {
        if (!project.isDefault() && !project.isDisposed()) {
            project.getService(ProjectRunStorage.class);
            RunPreferences.getInstance().applyTemporaryLimit();
            AiToolbarDefaults.getInstance().apply();
        }
        return Unit.INSTANCE;
    }
}
