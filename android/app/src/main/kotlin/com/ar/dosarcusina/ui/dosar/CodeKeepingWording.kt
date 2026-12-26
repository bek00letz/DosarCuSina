package com.ar.dosarcusina.ui.dosar

import com.ar.dosarcusina.app.wording.AppFieldFormatter
import com.ar.dosarcusina.core.values.DosarLocale
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.sections.CodePlace
import com.ar.dosarcusina.ui.locks.LockedWording

/**
 * The words of keeping a code typed into ordinary text as a „Cod secret” row
 * ([com.ar.dosarcusina.store.sections.AssetActions.keepCodes]), in one place, as the iOS app's
 * `CodeKeepingWording`. A code is named by its row's name, never by anything of its value.
 */
@Suppress("MaxLineLength") // Long Romanian String Catalog keys must remain single literals for UiWordsTest.
object CodeKeepingWording {
    /**
     * What a „Cod secret” row is: said under the switch that makes a row one and as the second line of the
     * notice that offers to keep a code as one, one sentence for both.
     */
    val whatASecretRowIs: String
        get() = Word.app("Ascuns ca un PIN. Nu intră în căutare, iar într-o copie de siguranță intră doar dacă are parolă.").written()

    /** The words of the notice under a saved note or row that holds a code ([CodeNotice]). */
    data class Notice(
        /** What it found: „Nota pare să aibă un cod: „Parola Wi-Fi”.”, „Rândul pare un cod.” */
        val title: String,
        /** The button that keeps it as a „Cod secret” row. */
        val keep: String,
        /** Said in place of the button where no section can keep it. */
        val nowhere: String,
        /** The button that puts the notice away. */
        val notACode: String,
        /** The toast once it is kept, with „Anulează”. */
        val kept: String,
    )

    /** The notice's words for what a place offers; [inRow] when the text is a row's value rather than a note. */
    fun notice(offer: CodePlace.Offer, inRow: Boolean): Notice = when (offer) {
        is CodePlace.Offer.WholeRow -> Notice(
            title = Word.app("Rândul pare un cod.").written(),
            keep = Word.app("Fă-l cod secret").written(),
            nowhere = nowhere(isSeveral = false),
            notACode = notACode(isSeveral = false),
            kept = kept(listOf(offer.label), isSeveral = false),
        )
        is CodePlace.Offer.InText -> {
            val names = offer.found.map { it.label }
            val isSeveral = names.size > 1
            Notice(
                title = found(names, inRow),
                keep = keep(isSeveral),
                nowhere = nowhere(isSeveral),
                notACode = notACode(isSeveral),
                kept = kept(names, isSeveral),
            )
        }
    }

    private fun found(names: List<String>, inRow: Boolean): String {
        val codes = Word.text(Word.app("%lld coduri", Word.count(names.size)).written())
        val listed = Word.text(list(names))
        return if (inRow) {
            Word.app("Rândul pare să aibă %@: %@.", codes, listed).written()
        } else {
            Word.app("Nota pare să aibă %@: %@.", codes, listed).written()
        }
    }

    private fun keep(isSeveral: Boolean): String =
        if (isSeveral) {
            Word.app("Păstrează-le ca coduri secrete").written()
        } else {
            Word.app("Păstrează-l ca cod secret").written()
        }

    /** Said where nothing can keep the codes (a household deadline's note, a firm's). */
    private fun nowhere(isSeveral: Boolean): String =
        if (isSeveral) {
            Word.app("Aici nu le pot păstra ca secrete: codurile secrete stau în Date importante, într-o secțiune.").written()
        } else {
            Word.app("Aici nu-l pot păstra ca secret: codurile secrete stau în Date importante, într-o secțiune.").written()
        }

    private fun notACode(isSeveral: Boolean): String =
        if (isSeveral) Word.app("Nu sunt coduri").written() else Word.app("Nu e un cod").written()

    /** „Am păstrat „Parola Wi-Fi” ca cod secret, în Date importante.” */
    private fun kept(names: List<String>, isSeveral: Boolean): String {
        val what = if (isSeveral) Word.app("coduri secrete").written() else Word.app("cod secret").written()
        return Word.app("Am păstrat %@ ca %@, în Date importante.", Word.text(list(names)), Word.text(what)).written()
    }

    /** Names in Romanian quotes, listed as Romanian lists them („„A”, „B” și „C””). */
    private fun list(names: List<String>): String = AppFieldFormatter.formatList(names.map { "„$it”" })

    /**
     * The suggestion about a [section]'s notes or rows that hold codes, by its name, never the code; with no
     * name (it is locked, or its name can't be said), only as a locked one.
     */
    fun suggestion(section: String?, count: Int): String {
        val toKeep = Word.app("%lld coduri de păstrat ca secrete", Word.count(count)).written()
        return if (section == null) LockedWording.section(toKeep) else named(section, toKeep)
    }

    /** A note with codes on something no section holds, by its [name] when it can be said. */
    fun nowhereSuggestion(name: String?, count: Int): String {
        val said = Word.app(
            "%lld coduri într-o notă. Scoate-le din notă: aici nu pot fi păstrate ca secrete.", Word.count(count),
        ).written()
        return if (name == null) said.replaceFirstChar { it.titlecase(DosarLocale.locale) } else named(name, said)
    }

    private fun named(name: String, said: String): String =
        Word.app("„%@”: %@", Word.text(name), Word.text(said)).written()

    /** Under the suggestions of codes in notes: what they leave as it was. */
    val suggestionFootnote: String
        get() = Word.app("Copiile de siguranță făcute înainte păstrează notele cum erau.").written()
}
