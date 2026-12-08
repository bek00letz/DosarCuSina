package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.search.SearchText
import com.ar.dosarcusina.core.values.option

/** Insurance cover types (RCA, CASCO, PAD, Home), backed by `providers.json` in `CaptureCatalog`. */
object InsuranceCover {
    const val RCA = "coverage.rca"
    const val CASCO = "coverage.casco"
    const val PAD = "coverage.pad"
    const val HOME = "coverage.home"

    val all: List<String> = listOf(RCA, CASCO, PAD, HOME)
    val options: List<CoverOptionSpec> get() = CaptureCatalog.builtIn.insuranceCovers.options
    val soleInsurers: Map<String, String> get() = CaptureCatalog.builtIn.insuranceCovers.soleInsurers

    fun label(key: String?): String? = key?.let { options.option(it)?.label }

    fun key(text: String?): String? = text?.let { options.option(it)?.key }

    fun read(text: String, among: List<String> = all): String? {
        val haystack = " ${SearchText.normalize(text)} "
        return CaptureCatalog.builtIn.insuranceCovers.words.firstOrNull { (cover, names) ->
            cover in among && names.any { haystack.contains(" $it ") }
        }?.first
    }
}
