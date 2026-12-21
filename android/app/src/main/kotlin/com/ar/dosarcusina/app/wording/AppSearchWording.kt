package com.ar.dosarcusina.app.wording

import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.core.search.SearchDetail
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.providers.ProviderTrade
import com.ar.dosarcusina.store.search.BinderSearchWording

/**
 * The app's words for what search indexes and shows (`BinderSearchWording`): field values via
 * [AppFieldFormatter], dates via [DosarFormat], trades via [tradeTitle], and „arhivat”.
 */
object AppSearchWording : BinderSearchWording {
    override fun shown(value: FieldValue, field: FieldDefinition): String = AppFieldFormatter.display(value, field)

    override fun line(details: List<SearchDetail>): String = details.mapNotNull { detail ->
        when (detail) {
            is SearchDetail.Text -> detail.text.takeIf { it.isNotEmpty() }
            is SearchDetail.Day -> DosarFormat.day(detail.day, detail.precision)
            is SearchDetail.Trades -> AppFieldFormatter.formatList(detail.keys.map(::trade)).takeIf { it.isNotEmpty() }
            SearchDetail.Archived -> Word.app("arhivat").written()
        }
    }.joinToString(SEPARATOR)

    override fun trade(key: String): String =
        ProviderTrade.of(key)?.let(::tradeTitle)?.written() ?: key

    /** The String Catalog key for a [ProviderTrade]. */
    fun tradeTitle(trade: ProviderTrade): Word = when (trade) {
        ProviderTrade.MECHANIC -> Word.app("Mecanic")
        ProviderTrade.TYRE_SHOP -> Word.app("Vulcanizare")
        ProviderTrade.INSPECTION_STATION -> Word.app("Stație ITP")
        ProviderTrade.BODY_SHOP -> Word.app("Tinichigerie")
        ProviderTrade.PLUMBER -> Word.app("Instalator")
        ProviderTrade.ELECTRICIAN -> Word.app("Electrician")
        ProviderTrade.GAS_TECHNICIAN -> Word.app("Tehnician gaze")
        ProviderTrade.BOILER_TECHNICIAN -> Word.app("Tehnician centrale")
        ProviderTrade.HVAC_TECHNICIAN -> Word.app("Tehnician aer condiționat")
        ProviderTrade.HANDYMAN -> Word.app("Meșter")
        ProviderTrade.VET -> Word.app("Veterinar")
        ProviderTrade.DOCTOR -> Word.app("Medic")
        ProviderTrade.DENTIST -> Word.app("Stomatolog")
        ProviderTrade.INSURANCE_AGENT -> Word.app("Agent de asigurări")
        ProviderTrade.INSURER -> Word.app("Asigurător")
        ProviderTrade.ACCOUNTANT -> Word.app("Contabil")
        ProviderTrade.TENANT -> Word.app("Chiriaș")
        ProviderTrade.EMERGENCY_CONTACT -> Word.app("Contact pentru urgențe")
        ProviderTrade.OTHER -> Word.app("Altceva")
    }

    private const val SEPARATOR = " · "
}
