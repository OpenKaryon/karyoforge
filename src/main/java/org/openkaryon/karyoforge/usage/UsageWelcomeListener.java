package org.openkaryon.karyoforge.usage;

import com.intellij.ide.AppLifecycleListener;

public final class UsageWelcomeListener implements AppLifecycleListener {
    @Override public void welcomeScreenDisplayed() { UsageOnboarding.offer(null); }
}
