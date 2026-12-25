package com.ar.dosarcusina.core.text

import com.ar.dosarcusina.core.values.RomanianText

/**
 * The words that name a code rather than a fact (a password, a PIN, an alarm's code), each with the
 * Romanian forms it is written in, as data: the one place that says whether a name is a code's, as the
 * iOS app's `CodeWords` (ios/DosarCuSina/Services/Security/CodeWords.swift). A row under Date importante
 * named with one starts as a secret (`CustomFact.looksLikeCode`), and a code typed into ordinary text is
 * found by them ([CodesInText]). Both apps' tests check them against shared/test-vectors/secret-rows.
 *
 * A name is a code's when one of the forms is in it as whole words ([RomanianText.WordMatch.WORD]): folded,
 * never the start or the middle of a longer word („pinguin”, „accesorii”), while digits or punctuation next
 * to it still part it from the rest („PIN2”, „PIN-ul”, „Wi-Fi”). Not „cod” alone: a client or POD code is an
 * ordinary identifier.
 */
object CodeWords {
    /**
     * A word, named in its plain form, with every form that counts, the plain one first. A form of several
     * words („wi fi”) is found with anything but letters and digits between them.
     */
    data class Word(val name: String, val forms: List<String>)

    /** A new word is a new entry; a word people write in another way, a new form. */
    val words: List<Word> = listOf(
        Word("parolă", listOf("parolă", "parola", "parole", "parolei", "parolele", "parolelor")),
        Word("password", listOf("password", "passwords")),
        Word("passcode", listOf("passcode", "passcodes")),
        Word("pin", listOf("pin", "pinul", "pinului", "pinuri", "pinurile", "pinurilor")),
        Word("puk", listOf("puk", "pukul", "pukului", "pukuri", "pukurile")),
        Word("wi-fi", listOf("wi fi", "wifi", "wifiul", "wifiului")),
        Word("alarmă", listOf("alarmă", "alarma", "alarme", "alarmei", "alarmele", "alarmelor")),
        Word(
            "interfon",
            listOf("interfon", "interfonul", "interfonului", "interfoane", "interfoanele", "interfoanelor"),
        ),
        Word("poartă", listOf("poartă", "poarta", "porțile", "porților")),
        Word("seif", listOf("seif", "seiful", "seifului", "seifuri", "seifurile", "seifurilor")),
        Word("acces", listOf("acces", "accesul", "accesului")),
    )

    /** Every form, compiled once and looked for in many words. */
    private val keywords: List<RomanianText.Keyword> by lazy {
        words.flatMap { it.forms }.map { RomanianText.Keyword(it, RomanianText.WordMatch.WORD) }
    }

    /** Whether [text] names a code. */
    fun namesACode(text: String): Boolean {
        val folded = RomanianText.fold(text)
        return keywords.any { it.isFound(folded) }
    }
}
