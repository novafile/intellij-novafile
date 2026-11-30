package dev.novafile.intellij

import com.intellij.openapi.editor.highlighter.EditorHighlighterFactory
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jetbrains.plugins.textmate.TextMateFileType
import org.jetbrains.plugins.textmate.TextMateService

class NovaFileTypeTest : BasePlatformTestCase() {
    override fun setUp() {
        super.setUp()
        // The bundled server, as on CI, which has no native one.
        NovaSettings.getInstance().state.server = NovaSettings.ServerChoice.BUNDLED
        // Bundles load asynchronously at startup.
        TextMateService.getInstance().ensureInitialized()
    }

    fun testExtensionsResolveToTheNovaBundle() {
        for (name in listOf("a.nova", "a.novs", "a.nova-patch")) {
            assertNotNull(name, TextMateService.getInstance().getLanguageDescriptorByFileName(name))
            assertSame(name, TextMateFileType.INSTANCE, myFixture.configureByText(name, "").virtualFile.fileType)
        }
    }

    fun testGrammarTokenizesNova() {
        val file = myFixture.configureByText("a.nova", "key: \"value\" # note\n")
        val highlighter = EditorHighlighterFactory.getInstance().createEditorHighlighter(project, file.virtualFile)
        highlighter.setText(file.text)
        val iterator = highlighter.createIterator(0)
        var tokens = 0
        while (!iterator.atEnd()) {
            tokens++
            iterator.advance()
        }
        assertTrue("expected the grammar to split the line into tokens, got $tokens", tokens > 3)
    }
}
