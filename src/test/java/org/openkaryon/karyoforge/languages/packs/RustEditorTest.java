package org.openkaryon.karyoforge.languages.packs;

import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.components.JBTextArea;
import com.intellij.util.ui.UIUtil;
import org.jetbrains.plugins.textmate.TextMateFileType;
import org.jetbrains.plugins.textmate.TextMateService;

import javax.swing.JComboBox;
import java.util.List;

public final class RustEditorTest extends BasePlatformTestCase {
    public void testStockRustGrammarAndEditorActionsWhenTheProfileIsDisabled() {
        String source = "fn main() { let value = 42; }\n";
        var grammar = TextMateService.getInstance().getLanguageDescriptorByFileName("main.rs");
        assertNotNull(grammar);
        assertEquals("source.rust", grammar.getScopeName().toString());
        var file = myFixture.configureByText("main.rs", source);
        assertSame(TextMateFileType.INSTANCE, file.getFileType());

        var highlighter = SyntaxHighlighterFactory.getSyntaxHighlighter(file.getFileType(), getProject(), file.getVirtualFile());
        var lexer = highlighter.getHighlightingLexer();
        lexer.start(source);
        boolean highlighted = false;
        while (lexer.getTokenType() != null) {
            if ("fn".equals(lexer.getTokenText())) highlighted = highlighter.getTokenHighlights(lexer.getTokenType()).length > 0;
            lexer.advance();
        }
        assertTrue("The Rust grammar highlights the fn keyword", highlighted);

        myFixture.getEditor().getCaretModel().moveToOffset(0);
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE);
        assertTrue(myFixture.getEditor().getDocument().getText().startsWith("//"));
        myFixture.configureByText("main.rs", "<caret>");
        myFixture.type("(");
        myFixture.checkResult("(<caret>)");
    }

    public void testLanguageSelectorKeepsAndAppliesEachDraft() throws Exception {
        var settings = LanguagePackSettings.getInstance();
        var previous = settings.getState();
        var configurable = new LanguagePacksConfigurable();
        try {
            settings.loadState(new LanguagePackSettings.Profiles());
            var panel = configurable.createComponent();
            var selector = UIUtil.findComponentsOfType(panel, JComboBox.class).getFirst();
            var arguments = UIUtil.findComponentsOfType(panel, JBTextArea.class).stream()
                    .filter(field -> "Arguments".equals(field.getAccessibleContext().getAccessibleName()))
                    .findFirst().orElseThrow();
            selector.setSelectedItem(LanguagePack.GO);
            arguments.setText("serve");
            selector.setSelectedItem(LanguagePack.RUST);
            assertEquals("", arguments.getText());
            arguments.setText("--log-file\nC:/path with spaces/rust.log");
            selector.setSelectedItem(LanguagePack.GO);
            assertEquals("serve", arguments.getText());
            assertTrue(configurable.isModified());
            configurable.apply();
            assertFalse(configurable.isModified());
            assertEquals(List.of("serve"), settings.profile(LanguagePack.GO).arguments);
            assertEquals(List.of("--log-file", "C:/path with spaces/rust.log"),
                    settings.profile(LanguagePack.RUST).arguments);
        } finally {
            configurable.disposeUIResources();
            settings.loadState(previous);
        }
    }

    public void testRustAndGoProfilesAreIndependent() {
        var settings = new LanguagePackSettings();
        var profile = new LanguagePackSettings.Profile();
        profile.enabled = true;
        profile.executable = "selected-go-server";
        settings.setProfile(LanguagePack.GO, profile);
        assertTrue(settings.profile(LanguagePack.GO).isConfigured());
        assertFalse(settings.profile(LanguagePack.RUST).isConfigured());
        assertTrue(LanguagePack.RUST.accepts("main.rs"));
        assertFalse(LanguagePack.RUST.accepts("main.go"));
    }
}
