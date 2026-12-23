package com.ar.dosarcusina.store.security

import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Tables

/**
 * Whether a step writes a code sealed to the binder's pair (any form after [SealedText.PREFIX], as
 * [BinderCodes.holdsSealedToAPair] reads it) that the section it writes didn't hold before: one typed
 * and sealed in this step, never one it kept as it was.
 */
internal object NewlySealedCodes {
    fun written(step: Step): Boolean {
        val changes = step.changes(Tables.assets)
        if (changes.saved.isEmpty()) return false
        val before = changes.replaced.associateBy { it.pk }
        return changes.saved.any { asset ->
            val held = before[asset.pk]?.let { BinderCodes.sealedIn(it).toSet() }.orEmpty()
            BinderCodes.sealedIn(asset).any { !it.startsWith(SealedText.PREFIX) && it !in held }
        }
    }
}
