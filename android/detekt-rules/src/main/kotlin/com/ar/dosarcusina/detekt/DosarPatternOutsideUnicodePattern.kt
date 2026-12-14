package com.ar.dosarcusina.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression

/**
 * Every pattern is compiled by `UnicodePattern` (core/text/UnicodePattern.kt). Kotlin's `Regex`,
 * `toRegex()` and `Pattern.compile` read `\d`, `\w`, `\s`, `\b` and case as ICU does on a phone
 * (Unicode's) but as ASCII on the JVM the tests run on, so a test can pass on a reading the phone
 * never makes, or fail on one it does. `UnicodePattern.regex` and `UnicodePattern.compile` read the
 * same on both, as the iPhone app's `NSRegularExpression` does.
 */
class DosarPatternOutsideUnicodePattern(config: Config) : Rule(
    config,
    "Patterns are compiled by UnicodePattern, which reads text the same on the phone and in the tests.",
) {
    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)
        val name = expression.calleeName ?: return
        val receiver = (expression.parent as? KtDotQualifiedExpression)
            ?.takeIf { it.selectorExpression == expression }
            ?.receiverExpression
            ?.text
        val own = when (name) {
            "Regex" -> receiver == null || receiver == "kotlin.text"
            "toRegex" -> true
            "compile" -> receiver == "Pattern" || receiver == "java.util.regex.Pattern"
            else -> false
        }
        if (!own) return
        report(Finding(Entity.from(expression), "$name reads ASCII in the tests and Unicode on a phone: $ADVICE"))
    }

    private companion object {
        const val ADVICE = "compile it with UnicodePattern.regex (or UnicodePattern.compile for a Pattern)."
    }
}
