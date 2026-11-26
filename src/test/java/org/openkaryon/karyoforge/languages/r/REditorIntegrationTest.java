package org.openkaryon.karyoforge.languages.r;

import com.intellij.ide.structureView.TreeBasedStructureViewBuilder;
import com.intellij.lang.LanguageBraceMatching;
import com.intellij.lang.LanguageCommenters;
import com.intellij.lang.LanguageStructureViewBuilder;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.openapi.util.Disposer;
import com.intellij.psi.PsiErrorElement;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jetbrains.r.RFileType;
import org.jetbrains.r.psi.api.RAssignmentStatement;
import org.jetbrains.r.psi.api.RFile;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public final class REditorIntegrationTest extends BasePlatformTestCase {
    public void testRFileUsesNativeEditingServicesWithoutAnInterpreter() {
        String source = """
                # Prepare a sample label.
                label <- function(name) {
                  paste("Sample", name)
                }
                """;
        var file = myFixture.configureByText("labels.R", source);
        assertInstanceOf(file, RFile.class);
        assertSame(RFileType.INSTANCE, file.getFileType());
        assertEmpty(PsiTreeUtil.findChildrenOfType(file, PsiErrorElement.class));

        var language = file.getLanguage();
        var highlighter = SyntaxHighlighterFactory.getSyntaxHighlighter(language, getProject(), file.getVirtualFile());
        assertNotNull(highlighter);
        var lexer = highlighter.getHighlightingLexer();
        var expected = Set.of("# Prepare a sample label.", "function", "\"Sample\"");
        var styled = new HashSet<String>();
        lexer.start(source);
        while (lexer.getTokenType() != null) {
            String token = source.substring(lexer.getTokenStart(), lexer.getTokenEnd());
            if (expected.contains(token) && highlighter.getTokenHighlights(lexer.getTokenType()).length > 0) {
                styled.add(token);
            }
            lexer.advance();
        }
        assertEquals(expected, styled);
        assertEquals("#", LanguageCommenters.INSTANCE.forLanguage(language).getLineCommentPrefix().trim());
        var braces = LanguageBraceMatching.INSTANCE.forLanguage(language);
        assertNotNull(braces);
        assertTrue(braces.getPairs().length > 0);

        var builder = LanguageStructureViewBuilder.INSTANCE.getStructureViewBuilder(file);
        assertInstanceOf(builder, TreeBasedStructureViewBuilder.class);
        var structure = ((TreeBasedStructureViewBuilder) builder).createStructureViewModel(myFixture.getEditor());
        try {
            assertTrue(Arrays.stream(structure.getRoot().getChildren())
                    .map(element -> element.getPresentation().getPresentableText())
                    .anyMatch(name -> name != null && name.startsWith("label")));
        } finally {
            Disposer.dispose(structure);
        }
    }

    public void testLocalCallResolvesToItsRDeclaration() {
        String source = "label <- function(name) paste(name)\nlabel('north')\n";
        myFixture.configureByText("local.R", source);
        assertDeclaration(source, "local.R");
    }

    public void testSourcedCallResolvesToTheSiblingScript() {
        myFixture.addFileToProject("labels.R", "label <- function(name) paste('Sample', name)\n");
        String source = "source('labels.R')\nlabel('north')\n";
        myFixture.configureByText("main.R", source);
        assertDeclaration(source, "labels.R");
    }

    public void testBrokenFunctionReachesTheEditorDiagnostics() {
        var file = myFixture.configureByText("broken.R", "label <- function(name {\n");
        assertFalse(PsiTreeUtil.findChildrenOfType(file, PsiErrorElement.class).isEmpty());
        assertTrue(myFixture.doHighlighting().stream()
                .anyMatch(highlight -> HighlightSeverity.ERROR.equals(highlight.getSeverity())));
    }

    private void assertDeclaration(String source, String fileName) {
        int call = source.lastIndexOf("label(");
        var reference = myFixture.getFile().findReferenceAt(call);
        assertNotNull("The R call has a navigation reference", reference);
        var target = reference.resolve();
        assertNotNull("The R declaration resolves in the editor", target);
        var declaration = PsiTreeUtil.getParentOfType(target, RAssignmentStatement.class, false);
        assertNotNull(declaration);
        assertTrue(declaration.isFunctionDeclaration());
        assertEquals("label", declaration.getName());
        assertEquals(fileName, declaration.getContainingFile().getName());
    }
}
