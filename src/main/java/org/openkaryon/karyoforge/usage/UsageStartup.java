package org.openkaryon.karyoforge.usage;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.startup.ProjectActivity;
import kotlin.Unit;
import kotlin.coroutines.Continuation;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class UsageStartup implements ProjectActivity {
    @Override public @Nullable Object execute(@NotNull Project project, @NotNull Continuation<? super Unit> continuation) {
        UsageUi.getInstance(project).requestRefresh(); UsageOnboarding.offer(project); return Unit.INSTANCE;
    }
}
