package org.openkaryon.karyoforge.languages.packs;

import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.openapi.options.ConfigurationException;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.UIUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.redhat.devtools.lsp4ij.LanguageServersRegistry;
import org.jetbrains.plugins.textmate.TextMateFileType;
import org.jetbrains.plugins.textmate.TextMateService;

import javax.swing.JComboBox;
import java.util.List;

public final class PhpEditorTest extends BasePlatformTestCase {
    public void testPhpUsesThePlatformGrammarAndNativeActions() {
        var file = myFixture.configureByText("Greeting.php", "<?php\nfunction greet() { return 42; }\n");
        assertSame(TextMateFileType.INSTANCE, file.getFileType());
        var grammar = TextMateService.getInstance().getLanguageDescriptorByFileName(file.getName());
        assertNotNull(grammar);
        assertEquals("text.html.php", grammar.getScopeName().toString());

        var syntax = SyntaxHighlighterFactory.getSyntaxHighlighter(file.getFileType(), getProject(), file.getVirtualFile());
        var lexer = syntax.getHighlightingLexer();
        lexer.start(file.getText());
        boolean colored = false;
        while (lexer.getTokenType() != null) {
            colored |= syntax.getTokenHighlights(lexer.getTokenType()).length > 0;
            lexer.advance();
        }
        assertTrue(colored);
        myFixture.getEditor().getCaretModel().moveToOffset(file.getText().indexOf("function"));
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE);
        assertTrue(myFixture.getEditor().getDocument().getText().lines().anyMatch(line -> line.stripLeading().matches("//\\s*function .*")));
        myFixture.configureByText("brackets.php", "<?php\n<caret>");
        myFixture.type("(");
        myFixture.checkResult("<?php\n(<caret>)");
    }

    public void testServerRootIsAnEditablePartOfTheSelectedProfile() throws Exception {
        var settings = LanguagePackSettings.getInstance();
        var previous = settings.getState();
        var configurable = new LanguagePacksConfigurable();
        try {
            settings.setProfile(LanguagePack.PHP, new LanguagePackSettings.Profile());
            var view = configurable.createComponent();
            var selector = UIUtil.findComponentOfType(view, JComboBox.class);
            assertNotNull(selector);
            selector.setSelectedItem(LanguagePack.PHP);
            var root = UIUtil.findComponentsOfType(view, JBTextField.class).stream()
                    .filter(field -> "Server workspace root".equals(field.getAccessibleContext().getAccessibleName()))
                    .findFirst().orElseThrow();
            root.setText("/project with space");
            selector.setSelectedItem(LanguagePack.RUST);
            selector.setSelectedItem(LanguagePack.PHP);
            assertEquals("/project with space", root.getText());
            assertTrue(configurable.isModified());
            configurable.apply();
            assertEquals("/project with space", settings.profile(LanguagePack.PHP).serverWorkspaceRoot);
            assertFalse(configurable.isModified());

            root.setText("/project/../other");
            assertThrows(ConfigurationException.class, configurable::apply);
            assertEquals("/project with space", settings.profile(LanguagePack.PHP).serverWorkspaceRoot);
        } finally {
            configurable.disposeUIResources();
            settings.loadState(previous);
        }
    }

    public void testPhpLanguageIdForSupportedSourceAndTemplateSuffixes() {
        var server = LanguageServersRegistry.getInstance().getServerDefinition(LanguagePack.PHP.serverId());
        assertNotNull(server);
        for (String name : List.of("foo.php", "foo.php4", "foo.php5", "foo.phtml", "foo.ctp")) {
            assertTrue(LanguagePack.PHP.accepts(name));
            assertEquals("php", server.getLanguageId(name));
        }
        assertFalse(LanguagePack.PHP.accepts("foo.php.txt"));
    }
}
