package org.openkaryon.karyoforge.languages.packs;

import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.redhat.devtools.lsp4ij.LanguageServersRegistry;
import org.jetbrains.yaml.YAMLFileType;
import org.jetbrains.yaml.psi.YAMLFile;
import org.jetbrains.yaml.psi.YAMLMapping;

public final class CwlEditorTest extends BasePlatformTestCase {
    static final String TOOL = """
            cwlVersion: v1.2
            class: CommandLineTool
            baseCommand: echo
            inputs: []
            outputs: []
            """;

    public void testCwlUsesYamlPsiAndEditorActionsWithTheServerDisabled() {
        assertFalse(LanguagePackSettings.getInstance().profile(LanguagePack.CWL).isConfigured());
        var file = myFixture.configureByText("command.cwl", TOOL);
        assertSame(YAMLFileType.YML, file.getFileType());
        var yaml = assertInstanceOf(file, YAMLFile.class);
        var mapping = assertInstanceOf(yaml.getDocuments().getFirst().getTopLevelValue(), YAMLMapping.class);
        var command = mapping.getKeyValueByKey("baseCommand");
        assertNotNull(command);
        assertEquals("echo", command.getValueText());

        myFixture.getEditor().getCaretModel().moveToOffset(0);
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE);
        assertTrue(myFixture.getEditor().getDocument().getText().startsWith("#"));
    }

    public void testCwlProfileUsesTheCwlLanguageIdAndRestrictsFileMatching() {
        var server = LanguageServersRegistry.getInstance().getServerDefinition(LanguagePack.CWL.serverId());
        assertNotNull(server);
        assertEquals("cwl", server.getLanguageId("command.cwl"));
        assertTrue(LanguagePack.CWL.accepts("command.cwl"));
        assertFalse(LanguagePack.CWL.accepts("command.cwl.yml"));
        assertFalse(LanguagePack.CWL.accepts("settings.yaml"));
    }
}
