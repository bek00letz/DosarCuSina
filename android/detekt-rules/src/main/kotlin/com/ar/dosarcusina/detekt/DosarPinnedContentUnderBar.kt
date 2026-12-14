package com.ar.dosarcusina.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * What a pinned action's screen or sheet scrolls keeps clear of its bar: `DSPinnedActionScaffold`
 * hands its content the padding the bar takes, and the content uses it, or its last rows (and the
 * field being typed in, with the keyboard up) sit under „Salvează”. The iPhone app's
 * `dsPinnedAction` insets its scroll view by itself.
 */
class DosarPinnedContentUnderBar(config: Config) : Rule(
    config,
    "A pinned action's content keeps clear of its bar with the padding the scaffold hands it.",
) {
    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)
        if (expression.calleeName != SCAFFOLD) return
        val content = content(expression) ?: return
        val parameter = content.valueParameters.singleOrNull()?.name ?: IMPLICIT
        val used = content.bodyExpression
            ?.collectDescendantsOfType<KtNameReferenceExpression> { it.getReferencedName() == parameter }
            .orEmpty()
            .isNotEmpty()
        if (used) return
        report(
            Finding(
                Entity.from(content),
                "$SCAFFOLD's content ignores the padding it is given, so its last rows sit under the " +
                    "pinned bar: name it (`{ clearOfBar -> …`) and put `.padding(clearOfBar)` after the " +
                    "content's verticalScroll.",
            ),
        )
    }

    /** The content lambda: the trailing one, or the argument named `content`. */
    private fun content(call: KtCallExpression): KtLambdaExpression? =
        call.lambdaArguments.lastOrNull()?.getLambdaExpression()
            ?: call.valueArguments
                .firstOrNull { it.getArgumentName()?.asName?.asString() == CONTENT }
                ?.getArgumentExpression() as? KtLambdaExpression

    private companion object {
        const val SCAFFOLD = "DSPinnedActionScaffold"
        const val CONTENT = "content"
        const val IMPLICIT = "it"
    }
}
