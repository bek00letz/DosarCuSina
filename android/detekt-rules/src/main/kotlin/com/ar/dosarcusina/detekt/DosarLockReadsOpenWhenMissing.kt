package com.ar.dosarcusina.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtConstantExpression
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * No lock read as open because what it names can't be found: `section?.let { locks.isLocked(…) } ?:
 * false` opens a deadline, a record or a route whose section another phone deleted or hasn't sent
 * yet. Locks fail closed: ask `BinderLocks.isLocked(lock, found)`, a deadline's or a record's by
 * its `lock`, which is open only for what names no section. The iOS app's
 * `lock-without-its-category` check.
 */
class DosarLockReadsOpenWhenMissing(config: Config) : Rule(
    config,
    "A lock whose section can't be found reads as locked while anything is, never as open.",
) {
    override fun visitBinaryExpression(expression: KtBinaryExpression) {
        super.visitBinaryExpression(expression)
        if (expression.operationToken != KtTokens.ELVIS) return
        val right = expression.right as? KtConstantExpression ?: return
        if (right.text != "false") return
        val asksALock = expression.left?.collectDescendantsOfType<KtCallExpression>().orEmpty()
            .any { it.calleeExpression?.text in LOCK_ANSWERS }
        if (asksALock) {
            report(
                Finding(
                    Entity.from(expression),
                    "A lock read as open when its section can't be found: use " +
                        "BinderLocks.isLocked(lock, found), which fails closed.",
                ),
            )
        }
    }

    private companion object {
        val LOCK_ANSWERS = setOf("isLocked", "isSensitive")
    }
}
