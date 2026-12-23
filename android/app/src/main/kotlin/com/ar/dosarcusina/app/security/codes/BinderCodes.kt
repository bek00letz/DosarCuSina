package com.ar.dosarcusina.app.security.codes

import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.core.values.MachineText
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.Asset
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The codes the binder keeps, as sealed: its sections' secret values and secret rows under Date
 * importante, read from what is stored, so the parts a later build wrote that this one doesn't read
 * count too, and a column that doesn't read as JSON counts by what its text holds.
 */
object BinderCodes {
    fun sealed(binder: BinderView): Sequence<String> = binder.all(Tables.assets).asSequence().flatMap(::sealedIn)

    /** The codes [asset] keeps, as sealed, wherever in its values and rows they are. */
    fun sealedIn(asset: Asset): Sequence<String> =
        sequenceOf(asset.valuesData, asset.customFactsData).filterNotNull().flatMap(::codesIn)

    /**
     * Whether any code is sealed in a form after the first ([SealedText.PREFIX]): sealed to a pair, whose
     * keys must then be kept here, so none is made in their place.
     */
    fun holdsSealedToAPair(binder: BinderView): Boolean = sealed(binder).any { !it.startsWith(SealedText.PREFIX) }

    /** Whether any code is still sealed in the first form: the key it opens with is still needed. */
    fun holdsFormBefore(binder: BinderView): Boolean = sealed(binder).any { it.startsWith(SealedText.PREFIX) }

    /**
     * [element] with every code in it, at any depth, sealed again where [again] gives its new form; the
     * same instance where it gives none, so what didn't change is never written.
     */
    fun resealing(element: JsonElement, again: (String) -> String?): JsonElement = when (element) {
        is JsonObject -> {
            val next = element.mapValues { (_, value) -> resealing(value, again) }
            if (next.all { (key, value) -> value === element[key] }) element else JsonObject(next)
        }
        is JsonArray -> {
            val next = element.map { resealing(it, again) }
            if (next.indices.all { next[it] === element[it] }) element else JsonArray(next)
        }
        is JsonPrimitive -> {
            val code = element.takeIf { it.isString }?.content?.takeIf(SealedText::isSealed)
            code?.let(again)?.let { JsonPrimitive(it) } ?: element
        }
    }

    private fun codesIn(text: String): Sequence<String> =
        MachineText.parseOrNull(text)?.let(::strings)?.flatMap(::formsIn) ?: formsIn(text)

    private fun strings(element: JsonElement): Sequence<String> = when (element) {
        is JsonObject -> element.values.asSequence().flatMap(::strings)
        is JsonArray -> element.asSequence().flatMap(::strings)
        is JsonPrimitive -> if (element.isString) sequenceOf(element.content) else emptySequence()
    }

    /** [text] itself when it is a code; else every code its text holds, from where each starts. */
    private fun formsIn(text: String): Sequence<String> {
        if (SealedText.isSealed(text)) return sequenceOf(text)
        return generateSequence(text.indexOf(SealedText.FORM_START).takeIf { it >= 0 }) { start ->
            text.indexOf(SealedText.FORM_START, start + 1).takeIf { it >= 0 }
        }.map { text.substring(it) }.filter(SealedText::isSealed)
    }
}
