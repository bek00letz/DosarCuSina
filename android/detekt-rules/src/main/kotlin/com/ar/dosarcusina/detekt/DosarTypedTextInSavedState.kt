package com.ar.dosarcusina.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtStringTemplateExpression
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * What a person types is never in what Android saves of the screen (saved instance state, which it may
 * write to disk): a form keeps it in memory with its draft (`rememberDraft`), a search beside the
 * router (`rememberTypedSearch`), a field in its form's text state.
 *
 * It refuses `rememberTextFieldState`, which saves the field's text, and a `rememberSaveable` that
 * holds text by its shape: a state that starts from words (`mutableStateOf("")`), or a field's
 * `TextFieldValue` or `TextFieldState`. An id or a key kept as text starts with none
 * (`mutableStateOf<String?>(null)`) and stays allowed.
 */
class DosarTypedTextInSavedState(config: Config) : Rule(
    config,
    "Typed text is kept in memory (rememberDraft, rememberTypedSearch), never in saved instance state.",
) {
    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)
        when (expression.calleeName) {
            "rememberTextFieldState" -> report(expression, "rememberTextFieldState writes the field's text")
            "rememberSaveable" -> if (holdsText(expression)) report(expression, "this rememberSaveable holds text")
        }
    }

    /** Whether the saveable starts a state from words, or holds a field's text value or state. */
    private fun holdsText(saveable: KtCallExpression): Boolean {
        val fieldText = saveable.collectDescendantsOfType<KtNameReferenceExpression>()
            .any { it.getReferencedName() in FIELD_TEXT }
        val startsFromWords = saveable.collectDescendantsOfType<KtCallExpression>().any { state ->
            state.calleeName == "mutableStateOf" &&
                state.valueArguments.firstOrNull()?.getArgumentExpression() is KtStringTemplateExpression
        }
        return fieldText || startsFromWords
    }

    private fun report(expression: KtCallExpression, what: String) = report(
        Finding(
            Entity.from(expression),
            "$what into what Android saves of the screen, which it may write to disk. Keep what a " +
                "person types in memory: a form's with its draft (rememberDraft), a search's beside the " +
                "router (rememberTypedSearch), a field's in remember.",
        ),
    )

    private companion object {
        val FIELD_TEXT = setOf("TextFieldValue", "TextFieldState")
    }
}
