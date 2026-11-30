package dev.novafile.intellij

import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jetbrains.plugins.textmate.TextMateService

class NovaHighlightingTest : BasePlatformTestCase() {
    override fun setUp() {
        super.setUp()
        TextMateService.getInstance().ensureInitialized()
    }

    fun testSchemaTokensGetNovaColors() {
        myFixture.configureByText("a.novs", "record Robot:\n  arm?: Arm @id(3)   # note\n  tags: set<string> @range(1..9)\ntype Pair = (string, i64)?\n")
        val colors = myFixture.doHighlighting()
            .filter { it.forcedTextAttributesKey != null }
            .associate { myFixture.file.text.substring(it.startOffset, it.endOffset) + "@" + it.startOffset to it.forcedTextAttributesKey }
        fun at(token: String, nth: Int = 0): Any? {
            var offset = -1
            repeat(nth + 1) { offset = myFixture.file.text.indexOf(token, offset + 1) }
            return colors["$token@$offset"]
        }
        assertEquals(NovaColors.TYPE, at("Robot"))
        assertEquals(NovaColors.FIELD, at("arm"))
        assertEquals(NovaColors.OPTIONAL, at("?"))
        assertEquals(NovaColors.TYPE, at("Arm"))
        assertEquals(NovaColors.ATTRIBUTE, at("@"))
        assertEquals(NovaColors.ATTRIBUTE, at("id"))
        assertEquals(DefaultLanguageHighlighterColors.LINE_COMMENT, at("#"))
        assertEquals(NovaColors.FIELD, at("tags"))
        assertEquals(NovaColors.TYPE, at("set"))
        assertEquals(NovaColors.TYPE, at("string"))
        assertEquals(NovaColors.ATTRIBUTE, at("range"))
        assertEquals(NovaColors.TYPE, at("i64"))
        // Tokens TextMate already colours keep its colour.
        assertNull(at("record"))
        assertNull(at("?", 1)) // the nullable marker is a keyword already
    }

    fun testDocumentsOnlyGetTheCommentFix() {
        myFixture.configureByText("a.nova", "name: x   # note\n")
        val keys = myFixture.doHighlighting().mapNotNull { it.forcedTextAttributesKey }
        assertEquals(listOf(DefaultLanguageHighlighterColors.LINE_COMMENT), keys)
    }
}
