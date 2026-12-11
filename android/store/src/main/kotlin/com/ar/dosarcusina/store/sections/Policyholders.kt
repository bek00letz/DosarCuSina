package com.ar.dosarcusina.store.sections

import com.ar.dosarcusina.archive.v3.ChoiceOption
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.catalog.DocumentFields
import com.ar.dosarcusina.catalog.MemberFields
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.core.subscriptions.ServiceKind
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.templates.behavior
import java.util.Locale

/**
 * The RCA bonus-malus classes, from M8 to B8, matching iOS `BonusMalusClass`
 * (Norma ASF nr. 20/2017): stored by key (`bonusMalus.b6`), written as printed (`B6`).
 */
object BonusMalusClass {
    private const val MAX_LEVEL = 8

    val printed: List<String> =
        (MAX_LEVEL downTo 1).map { "M$it" } + (0..MAX_LEVEL).map { "B$it" }

    fun storedKey(printed: String): String = "bonusMalus.${printed.lowercase(Locale.ROOT)}"

    val all: List<String> = printed.map(::storedKey)

    val options: List<ChoiceOption> = printed.map { ChoiceOption(key = storedKey(it), label = it) }

    fun key(text: String?): String? {
        val trimmed = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val upper = trimmed.uppercase(Locale.ROOT)
        return when {
            trimmed in all -> trimmed
            upper in printed -> storedKey(upper)
            else -> null
        }
    }

    fun label(key: String?): String? {
        val raw = key ?: return null
        return options.firstOrNull { it.key == raw }?.label
    }
}

/**
 * How a subscription is named from its provider and service, matching iOS `SubscriptionNaming`.
 */
object SubscriptionNaming {
    private const val FALLBACK = "Abonament"

    fun name(provider: String?, serviceKeyOrLabel: String?): String {
        val firm = provider?.trim()?.takeIf { it.isNotEmpty() }
        val service = ServiceKind.service(serviceKeyOrLabel)?.label
            ?: serviceKeyOrLabel?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            firm != null && service != null -> "$firm — $service"
            firm != null -> firm
            service != null -> service
            else -> FALLBACK
        }
    }
}

/**
 * The household's people as a policyholder may name one on an insurance policy or personal document,
 * matching iOS `Policyholders`.
 */
object Policyholders {
    data class Person(
        val asset: Asset,
        val name: String,
        val personalNumbers: List<String>,
        val bonusMalus: String?,
    )

    fun people(view: BinderView): List<Person> {
        val templates = view.all(Tables.templates)
        val assets = view.all(Tables.assets)
        val holderKeys = templates.filter { it.behavior.role == Role.HOLDER }.map { it.key }.toSet()
        val holders = assets.filter { it.templateKey in holderKeys }
        val docsByParent = assets.filter { it.parent != null }.groupBy { it.parent }
        return holders.map { holder ->
            val values = holder.keptValues.value
            val bonusMalus = (values[MemberFields.BONUS_MALUS] as? FieldValue.Text)?.value
            val docs = docsByParent[holder.pk].orEmpty()
            val cnps = docs.mapNotNull { doc ->
                (doc.keptValues.value[DocumentFields.PERSONAL_NUMBER] as? FieldValue.Text)?.value
                    ?.let(::digitsOnly)
                    ?.takeIf { it.isNotEmpty() }
            }.distinct()
            Person(asset = holder, name = holder.name, personalNumbers = cnps, bonusMalus = bonusMalus)
        }
    }

    /** Finds a unique holder matching [personalNumber] (first, when present) or folded [named]. */
    fun person(named: String?, personalNumber: String? = null, among: List<Person>): Person? {
        val cnp = personalNumber?.let(::digitsOnly)?.takeIf { it.isNotEmpty() }
        val byCnp = if (cnp != null) among.filter { cnp in it.personalNumbers } else emptyList()
        if (byCnp.size == 1) return byCnp.first()

        val target = named?.trim()?.takeIf { it.isNotEmpty() }?.let(RomanianText::fold) ?: return null
        val targetWords = RomanianText.words(target).toSet()
        if (targetWords.isEmpty()) return null
        return among.filter { person ->
            val personWords = RomanianText.words(RomanianText.fold(person.name)).toSet()
            personWords.isNotEmpty() && (personWords == targetWords || personWords.all { it in targetWords })
        }.singleOrNull()
    }

    fun bonusMalus(ofPolicyholder: String?, among: List<Person>): String? =
        person(named = ofPolicyholder, among = among)?.bonusMalus

    private fun digitsOnly(text: String): String = text.filter { it in '0'..'9' }
}
