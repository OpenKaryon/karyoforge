package org.openkaryon.karyoforge.run;

import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import java.util.Map;

public final class EnvironmentVariablesEditorTest extends BasePlatformTestCase {
    public void testNativeEditorPreservesLiteralValuesWhenInheritanceChanges() {
        var editor = new EnvironmentVariablesEditor();
        var values = Map.of("OPENKARYON_VALUE", "quote',=value\nsecond line", "OTHER", "back\\slash;literal");
        editor.setEnvs(values);
        assertEquals(values, editor.getEnvs());
        editor.setPassParentEnvs(false);
        assertEquals(values, editor.getEnvs());
        editor.setPassParentEnvs(true);
        assertEquals(values, editor.getEnvs());
    }

    public void testNativeEditorStillParsesInlineChangesAndRetainsCarriageReturns() {
        var editor = new EnvironmentVariablesEditor();
        editor.setEnvs(Map.of("LINE_ENDINGS", "first\r\nsecond"));
        assertEquals("first\r\nsecond", editor.getEnvs().get("LINE_ENDINGS"));
        editor.getComponent().getTextField().setText("FIRST=one;SECOND=two");
        assertEquals(Map.of("FIRST", "one", "SECOND", "two"), editor.getEnvs());
    }
}
