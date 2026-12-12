package com.ar.dosarcusina.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.psi.KtLiteralStringTemplateEntry
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtReferenceExpression

/**
 * No pattern flag Android refuses: its `java.util.regex` is ICU's, which throws for
 * `UNICODE_CHARACTER_CLASS` (inline, `(?U)`) and `CANON_EQ`, while the JVM the tests run on accepts
 * both, so the tests pass and the app stops on a phone. A pattern that reads people's text is
 * compiled by `UnicodePattern` (core/text/UnicodePattern.kt), which reads it as the iPhone app does
 * on both.
 */
class DosarPatternFlagAndroidRefuses(config: Config) : Rule(
    config,
    "Patterns that read text are compiled by UnicodePattern, never with a flag Android refuses.",
) {
    override fun visitReferenceExpression(expression: KtReferenceExpression) {
        super.visitReferenceExpression(expression)
        val name = (expression as? KtNameReferenceExpression)?.getReferencedName() ?: return
        if (name !in REFUSED) return
        report(Finding(Entity.from(expression), "$name is refused by Android's patterns: $ADVICE"))
    }

    override fun visitLiteralStringTemplateEntry(entry: KtLiteralStringTemplateEntry) {
        super.visitLiteralStringTemplateEntry(entry)
        if (INLINE.containsMatchIn(entry.text)) {
            report(Finding(Entity.from(entry), "An inline U flag is refused by Android's patterns: $ADVICE"))
        }
    }

    private companion object {
        val REFUSED = setOf("UNICODE_CHARACTER_CLASS", "CANON_EQ")

        /** `(?U)`, `(?iU)`, `(?U:…)`: the U among a group's flags, before any minus. */
        val INLINE = Regex("""\(\?[a-zA-Z]*U""")

        const val ADVICE = "the app stops on a phone though the tests pass. Compile it with UnicodePattern.compile."
    }
}
