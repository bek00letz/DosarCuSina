package com.ar.dosarcusina.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression

/**
 * Screens never open a save of their own (`unit.perform { … }`, `unit.performUndoable { … }`): the
 * store's actions do, each everything or nothing, as the iPhone app's views never write models. A
 * screen that saves a record and then, in a second save, something that goes with it (a paper, a
 * closed renewal) leaves half behind when the second fails, and its „Anulează” takes back only the
 * first. What goes together is one action's step (a paper is `KeptPaper`, kept by the action that
 * saves its record). The screens that still write are listed in detekt.yml's excludes, and that list
 * only shrinks.
 */
class DosarUnitOutsideActions(config: Config) : Rule(
    config,
    "Screens save through the store's actions, never a unit of their own.",
) {
    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)
        val name = expression.calleeName ?: return
        if (name !in OPENS) return
        val qualified = expression.parent as? KtDotQualifiedExpression ?: return
        if (qualified.selectorExpression != expression) return
        val receiver = qualified.receiverExpression.text
        if (receiver != UNIT && !receiver.endsWith(".$UNIT")) return
        report(
            Finding(
                Entity.from(expression),
                "A screen opens its own save with unit.$name: save through the store's action that does " +
                    "the whole step (a record and its paper together: KeptPaper), so it is all or nothing.",
            ),
        )
    }

    private companion object {
        const val UNIT = "unit"
        val OPENS = setOf("perform", "performUndoable")
    }
}
