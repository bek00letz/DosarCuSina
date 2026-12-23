package com.ar.dosarcusina.app.security.codes

import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.keptFacts
import com.ar.dosarcusina.store.schema.keptValues

/** The codes the binder keeps, as sealed: its sections' secret values and secret rows under Date importante. */
object BinderCodes {
    fun sealed(binder: BinderView): Sequence<String> = binder.all(Tables.assets).asSequence()
        .flatMap { asset ->
            asset.keptValues.value.storage.values.asSequence().mapNotNull { it.textValue } +
                asset.keptFacts.items.asSequence().map { it.value }
        }
        .filter(SealedText::isSealed)

    /**
     * Whether any code is sealed in a form after the first ([SealedText.PREFIX]): sealed to a pair, whose
     * keys must then be kept here, so none is made in their place.
     */
    fun holdsSealedToAPair(binder: BinderView): Boolean = sealed(binder).any { !it.startsWith(SealedText.PREFIX) }
}
