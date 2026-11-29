package org.openkaryon.karyoforge.setup;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.startup.ProjectActivity;
import kotlin.Unit;
import kotlin.coroutines.Continuation;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class ProjectSetupStartup implements ProjectActivity {
    static boolean allowed(Project project) {
        return !project.isDefault() && !project.isDisposed() && project.getBasePath() != null && SetupPreferences.getInstance().offersOnOpen()
                && org.openkaryon.karyoforge.usage.UsageRecommendations.projectOffersEnabled(project)
                && !PropertiesComponent.getInstance(project).getBoolean(ProjectSetupLauncher.DISMISSED, false);
    }
    static boolean shouldOffer(Project project) { return allowed(project) && !ApplicationManager.getApplication().isUnitTestMode(); }
    @Override public @Nullable Object execute(@NotNull Project project, @NotNull Continuation<? super Unit> continuation) {
        if (shouldOffer(project)) ProjectSetupLauncher.offer(project); return Unit.INSTANCE;
    }
}
