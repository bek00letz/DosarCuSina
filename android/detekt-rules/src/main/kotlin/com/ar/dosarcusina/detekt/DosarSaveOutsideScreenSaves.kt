package com.ar.dosarcusina.detekt

import com.intellij.psi.util.PsiTreeUtil
import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtCallableReferenceExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtQualifiedExpression

/**
 * Screens hand a binder's step to the pool only through their `ScreenSaves`, or a form's through its
 * `FormSaves`, never with a `withContext(Dispatchers.IO) { … }` or `launch(Dispatchers.IO) { … }` of
 * their own. Each step started that way runs whenever its thread gets to it, so two quick flips of one
 * switch can save the older value last and keep it; `ScreenSaves` runs them in the order tapped, away
 * from the main thread, and says a failure even once the screen has gone.
 *
 * A step is told by what it does, whatever the binder is called there: one of the binder's actions
 * asked to do something (`binder.assets.update(…)`, `obligations.snooze(…)`, `binder.examples::adopt`),
 * or the whole binder handed to a function, which can do anything with it. Reading is no step: the
 * snapshot, the kept files, the search, and what the actions only answer ([READS]).
 */
class DosarSaveOutsideScreenSaves(config: Config) : Rule(
    config,
    "Screens run a binder's step through their ScreenSaves, never on the pool by hand.",
) {
    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)
        if (expression.calleeName !in MOVES) return
        val dispatcher = expression.valueArguments.firstOrNull()?.getArgumentExpression()?.text ?: return
        if (dispatcher !in POOLS) return
        val block = expression.lambdaArguments.firstOrNull()?.getLambdaExpression() ?: return
        val saves = PsiTreeUtil.findChildrenOfType(block, KtCallExpression::class.java).any(::isStep) ||
            PsiTreeUtil.findChildrenOfType(block, KtCallableReferenceExpression::class.java).any(::isStep)
        if (!saves) return
        report(
            Finding(
                Entity.from(expression),
                "A screen runs a binder's step on the pool itself (${expression.calleeName}($dispatcher)): " +
                    "save through rememberScreenSaves().run(…), IN_ORDER for a switch or a small change, so " +
                    "steps run in the order tapped.",
            ),
        )
    }

    private fun isStep(call: KtCallExpression): Boolean {
        val arguments = call.valueArgumentList?.arguments.orEmpty()
        if (arguments.any { it.getArgumentExpression()?.lastName == BINDER }) return true
        if (call.calleeName in READS) return false
        val receiver = (call.parent as? KtQualifiedExpression)
            ?.takeIf { it.selectorExpression === call }
            ?.receiverExpression
        // A name on its own can be a list called so too, asked with a lambda alone (`templates.filter { … }`).
        val isAsked = receiver is KtQualifiedExpression || arguments.isNotEmpty()
        return isAsked && receiver?.lastName in ACTIONS
    }

    private fun isStep(reference: KtCallableReferenceExpression): Boolean =
        reference.receiverExpression?.lastName in ACTIONS &&
            reference.callableReference.getReferencedName() !in READS

    /** The name an expression ends with: `assets` for `graph.binder.assets` and for `assets` alone. */
    private val KtExpression.lastName: String?
        get() = when (this) {
            is KtNameReferenceExpression -> getReferencedName()
            is KtQualifiedExpression -> selectorExpression?.lastName
            else -> null
        }

    private companion object {
        const val BINDER = "binder"
        val MOVES = setOf("withContext", "launch")
        val POOLS = setOf("Dispatchers.IO", "Dispatchers.Default")

        /** The binder's actions, by their names on `OpenBinder`: what changes what is kept. */
        val ACTIONS = setOf(
            "templates", "obligations", "assets", "history", "providers", "issuerLessons", "attachments",
            "captureFiler", "repairs", "examples",
        )

        /** What the actions only answer, and the repair list looking again: no step of the person's. */
        val READS = setOf("effects", "hasExamples", "refresh", "seen")
    }
}
