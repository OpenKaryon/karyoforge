package org.openkaryon.karyoforge.languages.packs;

import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.xmlb.XmlSerializer;
import org.jetbrains.plugins.textmate.TextMateFileType;
import org.jetbrains.plugins.textmate.TextMateService;

import java.util.List;

public final class GoEditorTest extends BasePlatformTestCase {
    public void testStockGoGrammarAndEditorActionsWorkWithoutTheServer() {
        String source = "package main\nfunc main() { println(42) }\n";
        var grammar = TextMateService.getInstance().getLanguageDescriptorByFileName("main.go");
        assertNotNull(grammar);
        assertEquals("source.go", grammar.getScopeName().toString());

        var file = myFixture.configureByText("main.go", source);
        assertSame(TextMateFileType.INSTANCE, file.getFileType());
        var highlighter = SyntaxHighlighterFactory.getSyntaxHighlighter(file.getFileType(), getProject(), file.getVirtualFile());
        var lexer = highlighter.getHighlightingLexer();
        lexer.start(source);
        int colored = 0;
        while (lexer.getTokenType() != null) {
            assertTrue(lexer.getTokenEnd() > lexer.getTokenStart());
            if (highlighter.getTokenHighlights(lexer.getTokenType()).length > 0) colored++;
            lexer.advance();
        }
        assertTrue(colored > 0);

        myFixture.getEditor().getCaretModel().moveToOffset(0);
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE);
        assertTrue(myFixture.getEditor().getDocument().getText().startsWith("//"));
        myFixture.configureByText("main.go", "<caret>");
        myFixture.type("(");
        myFixture.checkResult("(<caret>)");
    }

    public void testDefaultGoProfileCannotStartAProcess() {
        assertTrue(LanguagePack.GO.accepts("main.go"));
        assertFalse(LanguagePack.GO.accepts("go.mod"));
        var saved = LanguagePackSettings.getInstance();
        var previous = saved.getState();
        try {
            saved.loadState(new LanguagePackSettings.Profiles());
            assertFalse(new PackServerFactory.Go().isEnabled(getProject()));
            assertThrows(IllegalStateException.class, () -> new PackServerFactory.Go().createConnectionProvider(getProject()));
        } finally {
            saved.loadState(previous);
        }
    }

    public void testProfilesRoundTripWithoutEvaluatingLiteralValues() {
        var saved = new LanguagePackSettings();
        var profile = new LanguagePackSettings.Profile();
        profile.enabled = true;
        profile.executable = "C:/Language Servers/gopls.exe";
        profile.arguments.addAll(List.of("--logfile=a b.log", "$(literal)", ""));
        profile.environment.put("GOFLAGS", "a b $literal");
        profile.initializationOptions = "{\"staticcheck\":false}";
        profile.serverSettings = "{\"gopls\":{\"semanticTokens\":true}}";
        saved.setProfile(LanguagePack.GO, profile);

        var xml = XmlSerializer.serialize(saved.getState());
        var restored = new LanguagePackSettings();
        restored.loadState(XmlSerializer.deserialize(xml, LanguagePackSettings.Profiles.class));
        var snapshot = restored.profile(LanguagePack.GO);
        assertEquals(profile, snapshot);
        snapshot.arguments.clear();
        snapshot.environment.clear();
        assertEquals(profile, restored.profile(LanguagePack.GO));
    }

    public void testInvalidExecutableAndMalformedOptionsAreRejected() {
        var profile = new LanguagePackSettings.Profile();
        profile.enabled = true;
        profile.executable = "gopls";
        assertThrows(IllegalArgumentException.class, profile::validate);
        assertThrows(IllegalArgumentException.class, () -> LanguagePackSettings.parseEnvironment("{\"ENV\":42}"));
        for (String json : List.of("[]", "{x:1}", "{\"x\":1} garbage", "{\"x\":NaN}")) {
            assertThrows(IllegalArgumentException.class, () -> LanguagePackSettings.parseObject(json, "Options"));
        }
        assertThrows(IllegalArgumentException.class,
                () -> LanguagePackSettings.parseObject("{\"x\":".repeat(70) + "0" + "}".repeat(70), "Options"));
    }
}
