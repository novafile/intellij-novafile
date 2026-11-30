package dev.novafile.intellij

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.highlighter.EditorHighlighterFactory
import com.intellij.openapi.fileTypes.PlainSyntaxHighlighter
import com.intellij.openapi.options.colors.AttributesDescriptor
import com.intellij.openapi.options.colors.ColorDescriptor
import com.intellij.openapi.options.colors.ColorSettingsPage
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import org.jetbrains.plugins.textmate.language.syntax.lexer.TextMateElementType

/**
 * Colours for schema tokens that IntelliJ's TextMate scope table leaves in the plain text colour. Each falls back to
 * the closest platform key, so colour schemes that style those keep working; types get explicit colours in
 * Default and Darcula (colorSchemes/Nova*.xml), because the platform's type keys are plain in both.
 */
object NovaColors {
    val FIELD = TextAttributesKey.createTextAttributesKey("NOVA_SCHEMA_FIELD", DefaultLanguageHighlighterColors.INSTANCE_FIELD)
    val OPTIONAL = TextAttributesKey.createTextAttributesKey("NOVA_SCHEMA_OPTIONAL", DefaultLanguageHighlighterColors.KEYWORD)
    val ATTRIBUTE = TextAttributesKey.createTextAttributesKey("NOVA_SCHEMA_ATTRIBUTE", DefaultLanguageHighlighterColors.METADATA)
    val TYPE = TextAttributesKey.createTextAttributesKey("NOVA_SCHEMA_TYPE", DefaultLanguageHighlighterColors.CLASS_NAME)
}

/**
 * Recolours TextMate tokens of NOVA files by their innermost scope. TextMate maps scopes to colours by a fixed
 * table that offers no extension point; this annotator adds the missing colours on top.
 */
class NovaHighlightingAnnotator : Annotator, DumbAware {
    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        // TextMate files are a single PSI leaf, so the whole file is lexed once, at the file element.
        if (element !is PsiFile) return
        val file = element.originalFile.virtualFile ?: return
        if (file.extension !in LANGUAGE_IDS) return
        val highlighter = EditorHighlighterFactory.getInstance().createEditorHighlighter(element.project, file)
        highlighter.setText(element.text)
        val tokens = highlighter.createIterator(0)
        while (!tokens.atEnd()) {
            val scope = (tokens.tokenType as? TextMateElementType)?.scope?.scopeName?.toString()
            scope?.let(::colorFor)?.let {
                holder.newSilentAnnotation(HighlightSeverity.INFORMATION).range(TextRange(tokens.start, tokens.end)).textAttributes(it).create()
            }
            tokens.advance()
        }
    }
}

/** The colour for a token whose innermost TextMate scope is [scope], or null to keep TextMate's. */
internal fun colorFor(scope: String): TextAttributesKey? = when {
    // TextMate's `punctuation` entry outranks the comment colour for the leading `#`.
    scope.startsWith("punctuation.definition.comment.") -> DefaultLanguageHighlighterColors.LINE_COMMENT
    !scope.endsWith(".nova-schema") -> null
    scope.startsWith("variable.other.property.") -> NovaColors.FIELD
    scope.startsWith("keyword.operator.optional.") -> NovaColors.OPTIONAL
    scope.startsWith("entity.other.attribute-name.") || scope.startsWith("punctuation.definition.attribute.") -> NovaColors.ATTRIBUTE
    scope.startsWith("support.type.builtin") || scope.startsWith("entity.name.type.") -> NovaColors.TYPE
    else -> null
}

/** Settings → Editor → Color Scheme → NOVA. */
class NovaColorSettingsPage : ColorSettingsPage {
    override fun getDisplayName() = "NOVA"
    override fun getIcon() = null
    override fun getHighlighter() = PlainSyntaxHighlighter()
    override fun getColorDescriptors(): Array<ColorDescriptor> = ColorDescriptor.EMPTY_ARRAY
    override fun getAttributeDescriptors() = arrayOf(
        AttributesDescriptor("Schema//Field name", NovaColors.FIELD),
        AttributesDescriptor("Schema//Optional field marker", NovaColors.OPTIONAL),
        AttributesDescriptor("Schema//Attribute (@id, @range, …)", NovaColors.ATTRIBUTE),
        AttributesDescriptor("Schema//Type", NovaColors.TYPE),
    )
    override fun getAdditionalHighlightingTagToDescriptorMap() =
        mapOf("field" to NovaColors.FIELD, "opt" to NovaColors.OPTIONAL, "attr" to NovaColors.ATTRIBUTE, "type" to NovaColors.TYPE)

    override fun getDemoText() = """
        record <type>Robot</type>:
          <field>name</field>: <type>string</type> <attr>@len</attr>(..64, utf8) <attr>@id</attr>(1)
          <field>speed</field>: <type>f32</type> <attr>@range</attr>(0..10) <attr>@id</attr>(2)
          <field>arm</field><opt>?</opt>: <type>Arm</type> <attr>@id</attr>(3)
          <field>tags</field>: <type>set</type><<type>string</type>> <attr>@id</attr>(4)
    """.trimIndent()
}
