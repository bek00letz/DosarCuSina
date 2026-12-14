package com.ar.dosarcusina.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtValueArgument
import org.jetbrains.kotlin.psi.KtValueArgumentList

/**
 * A screen counts from `LocalToday` (ui/ds/DSToday.kt), never from a day it reads itself: a
 * composable that reads `DosarCalendar.today()` or `zone()` as it draws keeps that day after
 * midnight, a move to another time zone or the clock being set, because nothing tells it to draw
 * again (and inside `remember` it never reads it again at all). What a tap does reads the clock as
 * it happens, so a handler (`onClick = { … }`, `launch { … }`) may.
 */
class DosarTodayOutsideClock(config: Config) : Rule(
    config,
    "Screens count from LocalToday, which follows midnight and the clock, never a day of their own.",
) {
    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)
        val name = expression.calleeName ?: return
        if (name !in READS) return
        val qualified = expression.parent as? KtDotQualifiedExpression ?: return
        if (qualified.selectorExpression != expression) return
        if (!qualified.receiverExpression.text.endsWith(CALENDAR)) return
        val function = expression.enclosingNamedFunction() ?: return
        if (!function.isAnnotated(COMPOSABLE) || inHandler(expression, function)) return
        report(
            Finding(
                Entity.from(expression),
                "$CALENDAR.$name() in a composable stays as it was read after midnight or a new time " +
                    "zone: read LocalToday.current (its day and zone) instead.",
            ),
        )
    }

    /** Whether the read is inside a lambda that runs when something happens, not as it draws. */
    private fun inHandler(element: KtCallExpression, function: KtNamedFunction): Boolean {
        var current = element.parent
        while (current != null && current != function) {
            if (current is KtLambdaExpression && runsOnAnEvent(current)) return true
            current = current.parent
        }
        return false
    }

    private fun runsOnAnEvent(lambda: KtLambdaExpression): Boolean {
        val argument = lambda.parent as? KtValueArgument ?: return false
        val named = argument.getArgumentName()?.asName?.asString()
        val owner = argument.parent.let { if (it is KtValueArgumentList) it.parent else it } as? KtCallExpression
        val callee = owner?.calleeName.orEmpty()
        return named?.startsWith(EVENT) ?: (callee in HANDLERS || callee.startsWith(EVENT))
    }

    private companion object {
        const val CALENDAR = "DosarCalendar"
        const val COMPOSABLE = "Composable"
        const val EVENT = "on"
        val READS = setOf("today", "zone")
        val HANDLERS = setOf("launch", "async", "clickable", "combinedClickable")
    }
}
