package com.ar.dosarcusina.detekt

import com.intellij.psi.util.PsiTreeUtil
import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression

/**
 * Screens hand a binder's step to the pool only through their `ScreenSaves`, never with a
 * `withContext(Dispatchers.IO) { binder… }` or `launch(Dispatchers.IO) { binder… }` of their own.
 * Each step started that way runs whenever its thread gets to it, so two quick flips of one switch can
 * save the older value last and keep it; `ScreenSaves` runs them in the order tapped, away from the
 * main thread, and says a failure even once the screen has gone. The screens that still move a step
 * to the pool themselves are listed in detekt.yml's excludes, and that list only shrinks.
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
        val namesBinder = PsiTreeUtil.findChildrenOfType(block, KtNameReferenceExpression::class.java)
            .any { it.getReferencedName() == BINDER }
        if (!namesBinder) return
        report(
            Finding(
                Entity.from(expression),
                "A screen runs a binder's step on the pool itself (${expression.calleeName}($dispatcher)): " +
                    "save through rememberScreenSaves().run(…), IN_ORDER for a switch or a small change, so " +
                    "steps run in the order tapped.",
            ),
        )
    }

    private companion object {
        const val BINDER = "binder"
        val MOVES = setOf("withContext", "launch")
        val POOLS = setOf("Dispatchers.IO", "Dispatchers.Default")
    }
}
