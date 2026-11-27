package org.openkaryon.karyoforge.run;

import com.intellij.execution.configuration.EnvironmentVariablesComponent;

/** Keep literal line breaks when the native editor refreshes its single-line summary. */
public final class EnvironmentVariablesEditor extends EnvironmentVariablesComponent {
    public EnvironmentVariablesEditor() {
        getComponent().getTextField().getDocument().putProperty("filterNewlines", false);
    }
}
