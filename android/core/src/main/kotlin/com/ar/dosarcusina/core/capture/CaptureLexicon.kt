package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.search.SearchText
import com.ar.dosarcusina.core.values.MachineText
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The capture lexicon the build carries can't be read: a broken build, never something to guess around. */
class CaptureLexiconError(message: String) : IllegalStateException(message)

/** Address label role on bills, contracts, and policies. */
enum class AddressLabelRole { PLACE, OTHER }

/**
 * The words capture's shared readers look for that are no one kind's, as the iOS app declares them once
 * (`CaptureLexicon` in ios/DosarCuSina/Services/Capture/CaptureLexicon.swift): exported by its tests to
 * `shared/catalog/capture/lexicon.json` (`CaptureLexiconExportTests`), copied into this module's resources
 * as it is built, and read here. Android never keeps a list of its own.
 */
@Suppress("LongParameterList")
class CaptureLexicon private constructor(
    val labourWords: List<String>,
    val nonItemWords: List<String>,
    val buyerLabels: List<String>,
    val issuerPrefixes: List<String>,
    val companyForms: List<String>,
    val supplyAddressLabels: List<Pair<AddressLabelRole, List<String>>>,
    val holderAddressLabels: List<String>,
    val policyholderNeighbourLabels: List<String>,
    val identityWords: List<String>,
    val wholeSignalWords: Set<String>,
) {
    companion object {
        private const val RESOURCE = "/com/ar/dosarcusina/core/capture/lexicon.json"

        /** The lexicon this build carries, read once. */
        val builtIn: CaptureLexicon by lazy {
            val stream = CaptureLexicon::class.java.getResourceAsStream(RESOURCE)
                ?: throw CaptureLexiconError("lexicon.json isn't in the build: core copies shared/catalog/capture/")
            read(stream.use { it.readBytes().decodeToString() })
        }

        private fun fail(message: String): Nothing = throw CaptureLexiconError(message)

        /** The lexicon in [text], as `lexicon.json` writes it. */
        fun read(text: String): CaptureLexicon {
            val root = MachineText.parseOrNull(text) as? JsonObject ?: fail("lexicon.json isn't a JSON object")
            val supplyArray = root["supplyAddressLabels"] as? JsonArray
                ?: fail("lexicon.json missing supplyAddressLabels")
            val supply = supplyArray.map { element ->
                val obj = element as? JsonObject ?: fail("supplyAddressLabels entry isn't object")
                val roleName = (obj["role"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    ?: fail("supplyAddressLabels entry missing role")
                val role = if (roleName == "place") AddressLabelRole.PLACE else AddressLabelRole.OTHER
                role to stringList(obj, "labels")
            }

            return CaptureLexicon(
                labourWords = stringList(root, "labourWords"),
                nonItemWords = stringList(root, "nonItemWords"),
                buyerLabels = stringList(root, "buyerLabels"),
                issuerPrefixes = stringList(root, "issuerPrefixes"),
                companyForms = stringList(root, "companyForms"),
                supplyAddressLabels = supply,
                holderAddressLabels = stringList(root, "holderAddressLabels"),
                policyholderNeighbourLabels = stringList(root, "policyholderNeighbourLabels"),
                identityWords = stringList(root, "identityWords"),
                wholeSignalWords = stringList(root, "wholeSignalWords").toSet(),
            )
        }

        private fun stringList(obj: JsonObject, key: String): List<String> {
            val array = obj[key] as? JsonArray
                ?: throw CaptureLexiconError("lexicon.json missing $key")
            return array.map { item ->
                (item as? JsonPrimitive)?.takeIf { it.isString }?.content
                    ?: throw CaptureLexiconError("lexicon.json's $key contains non-string")
            }
        }
    }
}

/**
 * Labour lines aren't parts, so they never get a part's key, as the iOS app's `LabourLine`.
 */
object LabourLine {
    /** Whether [description] is labour: one of the lexicon's words starts a word of it, in order. */
    fun matches(description: String, lexicon: CaptureLexicon = CaptureLexicon.builtIn): Boolean {
        val text = SearchText.normalize(description)
        return lexicon.labourWords.any { SearchText.containsPhrase(text, it) }
    }

    /**
     * The names of what was done, without the labour: what a visit's title counts and names. A visit that
     * lists only labour keeps it, so its title still says what it was.
     */
    fun work(names: List<String>, lexicon: CaptureLexicon = CaptureLexicon.builtIn): List<String> {
        val work = names.filterNot { matches(it, lexicon) }
        return work.ifEmpty { names }
    }
}
