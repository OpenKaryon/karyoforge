package org.openkaryon.karyoforge.settings;

import com.intellij.openapi.util.Disposer;
import com.intellij.execution.RunManager;
import com.intellij.execution.impl.ConfigurationSettingsEditorWrapper;
import com.intellij.openapi.util.JDOMUtil;
import com.intellij.openapi.util.registry.Registry;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.python.run.PythonConfigurationType;
import com.jetbrains.python.run.PythonRunConfiguration;
import org.jdom.Element;

/** Probe the real bundled Python editor without modifying a project on disk. */
public final class ImportedPythonRunConfigurationTest extends BasePlatformTestCase {
    public void testMissingInterpreterOptionsCanResetFragmentedEditorWithoutChangingConfiguration() throws Exception {
        var manager = RunManager.getInstance(getProject());
        var managed = manager.createConfiguration("Imported demo", PythonConfigurationType.getInstance().getFactory());
        manager.addConfiguration(managed);
        PythonRunConfiguration imported = (PythonRunConfiguration) managed.getConfiguration();
        Element xml = JDOMUtil.load("""
                <configuration name="Imported demo" type="PythonConfigurationType" factoryName="Python">
                  <option name="SCRIPT_NAME" value="demo.py"/>
                  <option name="PARAMETERS" value="--imported"/>
                  <option name="WORKING_DIRECTORY" value="."/>
                  <option name="IS_MODULE_SDK" value="true"/>
                </configuration>
                """);
        String inputBefore = JDOMUtil.writeElement(xml);
        imported.readExternal(xml);
        assertNull("Missing options must remain absent in the original configuration model", imported.getInterpreterOptions());
        var savedBefore = new Element("configuration");
        imported.writeExternal(savedBefore);
        var registry = Registry.get("python.new.run.config");
        boolean previous = registry.asBoolean();
        registry.setValue(true);
        var editor = ConfigurationSettingsEditorWrapper.createWrapper(managed);
        try {
            assertNotNull(editor.getComponent());
            editor.resetFrom(managed);
            assertEquals("--imported", ((PythonRunConfiguration) editor.getSnapshot().getConfiguration()).getScriptParameters());
            assertEquals("--imported", imported.getScriptParameters());
            assertEquals(inputBefore, JDOMUtil.writeElement(xml));
            var savedAfter = new Element("configuration");
            imported.writeExternal(savedAfter);
            assertEquals("Merely reading the editor must not mutate serialized options",
                    JDOMUtil.writeElement(savedBefore), JDOMUtil.writeElement(savedAfter));
        } finally {
            Disposer.dispose(editor);
            registry.setValue(previous);
        }
    }

    public void testSwitchingFormsDoesNotKeepParametersFromAnotherConfiguration() throws Exception {
        var manager = RunManager.getInstance(getProject());
        var factory = PythonConfigurationType.getInstance().getFactory();
        var first = manager.createConfiguration("Other configuration", factory);
        var second = manager.createConfiguration("Imported configuration", factory);
        manager.addConfiguration(first);
        manager.addConfiguration(second);
        PythonRunConfiguration one = (PythonRunConfiguration) first.getConfiguration();
        one.setScriptName("other.py"); one.setScriptParameters("--other");
        PythonRunConfiguration two = (PythonRunConfiguration) second.getConfiguration();
        two.readExternal(JDOMUtil.load("""
                <configuration><option name="SCRIPT_NAME" value="imported.py"/>
                <option name="PARAMETERS" value="--imported"/><option name="IS_MODULE_SDK" value="true"/>
                <option name="WORKING_DIRECTORY" value="."/></configuration>
                """));
        var registry = Registry.get("python.new.run.config");
        boolean previous = registry.asBoolean(); registry.setValue(true);
        var editor = ConfigurationSettingsEditorWrapper.createWrapper(first);
        try {
            editor.getComponent();
            editor.resetFrom(first);
            assertEquals("--other", ((PythonRunConfiguration) editor.getSnapshot().getConfiguration()).getScriptParameters());
            editor.resetFrom(second);
            assertEquals("--imported", ((PythonRunConfiguration) editor.getSnapshot().getConfiguration()).getScriptParameters());
            editor.resetFrom(first);
            assertEquals("--other", ((PythonRunConfiguration) editor.getSnapshot().getConfiguration()).getScriptParameters());
            assertEquals("--other",one.getScriptParameters()); assertEquals("--imported",two.getScriptParameters());
            assertNull(two.getInterpreterOptions());
        } finally { Disposer.dispose(editor); registry.setValue(previous); }
    }

    public void testVisibilityPreservesExplicitInterpreterOptionsAndWhitespace() throws Exception {
        var manager = RunManager.getInstance(getProject());
        var settings = manager.createConfiguration("Explicit options", PythonConfigurationType.getInstance().getFactory());
        manager.addConfiguration(settings);
        var config = (PythonRunConfiguration) settings.getConfiguration();
        config.setScriptName("demo.py"); config.setScriptParameters("--preserved");
        var registry = Registry.get("python.new.run.config");
        boolean previous = registry.asBoolean(); registry.setValue(true);
        var editor = ConfigurationSettingsEditorWrapper.createWrapper(settings);
        try {
            editor.getComponent();
            for (String value : new String[]{"", "  ", "-X dev -W error"}) {
                config.setInterpreterOptions(value);
                var before = new Element("configuration"); config.writeExternal(before);
                editor.resetFrom(settings);
                var snapshot = (PythonRunConfiguration) editor.getSnapshot().getConfiguration();
                // Hidden blank options retain upstream editor behavior; nonblank options must round-trip exactly.
                if (!value.isBlank()) assertEquals(value, snapshot.getInterpreterOptions());
                var after = new Element("configuration"); config.writeExternal(after);
                assertEquals(JDOMUtil.writeElement(before),JDOMUtil.writeElement(after));
            }
        } finally { Disposer.dispose(editor); registry.setValue(previous); }
    }
}
