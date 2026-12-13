package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import java.time.Instant

/**
 * Reads the ICAO Doc 9303 machine-readable zone on passports (TD3) and ID cards (TD1, TD2).
 * Where only letters stand (the country codes, the names) a digit is read as its look-alike
 * letter ([MRZRepair.letters]), so a nationality read "R0U" is "ROU".
 */
@Suppress("MagicNumber", "TooManyFunctions")
object MRZParser {
    enum class Format(val raw: String, val lineLength: Int, val lineCount: Int) {
        TD1("td1", 30, 3),
        TD2("td2", 36, 2),
        TD3("td3", 44, 2),
        ;

        companion object {
            fun ofRaw(raw: String): Format? = entries.firstOrNull { it.raw == raw }
        }
    }

    data class Result(
        val format: Format,
        val documentCode: String,
        val issuingCountry: String,
        val documentNumber: String,
        val nationality: String,
        val birthDate: CalendarDay?,
        val sex: String?,
        val expiryDate: CalendarDay?,
        val surname: String,
        val givenNames: String,
        val optionalData: String,
        val documentNumberValid: Boolean,
        val birthDateValid: Boolean,
        val expiryDateValid: Boolean,
        val compositeValid: Boolean,
    ) {
        val allChecksValid: Boolean
            get() = documentNumberValid && birthDateValid && expiryDateValid && compositeValid

        val isPassport: Boolean get() = documentCode.startsWith("P")

        val passingChecks: Int
            get() = listOf(documentNumberValid, birthDateValid, expiryDateValid, compositeValid).count { it }
    }

    private const val MIN_CANDIDATE_LEN = 28
    private const val MAX_CANDIDATE_LEN = 46
    private const val MAX_FIT_DELTA = 2
    private const val YYMMDD_LEN = 6

    fun parse(text: String, referenceAt: Instant = Instant.now()): Result? {
        val candidates = candidateLines(text)
        var best: Result? = null
        for (format in listOf(Format.TD3, Format.TD1, Format.TD2)) {
            val lines = candidates.mapNotNull { fit(it, format.lineLength) }
            if (lines.size < format.lineCount) continue
            for (start in 0..(lines.size - format.lineCount)) {
                val window = lines.subList(start, start + format.lineCount)
                val result = parseLines(window, format, referenceAt) ?: continue
                if (result.allChecksValid) return result
                if (best == null || result.passingChecks > best.passingChecks) best = result
            }
        }
        return best
    }

    fun checkDigit(field: String): Int? = MRZRepair.checkDigit(field)

    internal fun candidateLines(text: String): List<String> =
        text.split('\n', '\r')
            .map { line ->
                line.uppercase()
                    .replace("«", "<<")
                    .replace("‹", "<")
                    .filterNot { it.isWhitespace() }
            }
            .filter { line ->
                line.length in MIN_CANDIDATE_LEN..MAX_CANDIDATE_LEN &&
                    line.contains('<') &&
                    line.all { it == '<' || it in 'A'..'Z' || it in '0'..'9' }
            }

    internal fun fit(line: String, length: Int): String? {
        if (line.length == length) return line
        if (line.length < length && length - line.length <= MAX_FIT_DELTA) {
            return line + "<".repeat(length - line.length)
        }
        if (line.length > length && line.length - length <= MAX_FIT_DELTA) {
            val trimmed = line.dropLast(line.length - length)
            val removed = line.takeLast(line.length - length)
            return if (removed.all { it == '<' }) trimmed else null
        }
        return null
    }

    internal fun parseLines(lines: List<String>, format: Format, referenceAt: Instant): Result? {
        if (lines.size != format.lineCount || lines.any { it.length != format.lineLength }) return null
        val today = DosarCalendar.day(referenceAt)
        return when (format) {
            Format.TD3 -> parseTd3(lines[0], lines[1], today)
            Format.TD2 -> parseTd2(lines[0], lines[1], today)
            Format.TD1 -> parseTd1(lines[0], lines[1], lines[2], today)
        }
    }

    private fun parseTd3(l1: String, l2: String, today: CalendarDay): Result? {
        if (l1[0] != 'P') return null
        val birthWin = CaptureConsistency.window(CaptureFieldKeys.BIRTH_DATE, CaptureDocumentKind.PASSPORT, today)
        val expWin = CaptureConsistency.window(CaptureFieldKeys.EXPIRY_DATE, CaptureDocumentKind.PASSPORT, today)
        val (surname, given) = parseNames(l1.substring(5, 44))
        var doc = MRZRepair.checked(l2.substring(0, 9), l2[9], MRZRepair.FieldContent.ALPHANUMERIC)
        val birth = MRZRepair.checked(l2.substring(13, 19), l2[19], MRZRepair.FieldContent.NUMERIC)
        val expiry = MRZRepair.checked(l2.substring(21, 27), l2[27], MRZRepair.FieldContent.NUMERIC)
        val rawOptional = l2.substring(28, 42)
        var optional = if (l2[42] == '<' && rawOptional.all { it == '<' }) {
            MRZRepair.CheckedField(rawOptional, "<", true, rawOptional)
        } else {
            MRZRepair.checked(rawOptional, l2[42], MRZRepair.FieldContent.ALPHANUMERIC)
        }
        val composite = doc.value + doc.check + birth.value + birth.check +
            expiry.value + expiry.check + optional.value + l2[42]
        val compositeValid = optional.valid && checkDigit(composite) == MRZRepair.checkValue(l2[43])
        if (!compositeValid) {
            doc = doc.unrepaired
            optional = optional.unrepaired
        }
        return Result(
            format = Format.TD3,
            documentCode = cleanFiller(MRZRepair.letters(l1.substring(0, 2))),
            issuingCountry = cleanFiller(MRZRepair.letters(l1.substring(2, 5))),
            documentNumber = cleanFiller(doc.value),
            nationality = cleanFiller(MRZRepair.letters(l2.substring(10, 13))),
            birthDate = dayFromYYMMDD(birth.value, birthWin),
            sex = sexValue(l2[20]),
            expiryDate = dayFromYYMMDD(expiry.value, expWin),
            surname = surname,
            givenNames = given,
            optionalData = cleanFiller(optional.value),
            documentNumberValid = doc.valid,
            birthDateValid = birth.valid,
            expiryDateValid = expiry.valid,
            compositeValid = compositeValid,
        )
    }

    private fun parseTd2(l1: String, l2: String, today: CalendarDay): Result? {
        if (l1[0] !in "IAC") return null
        val birthWin = CaptureConsistency.window(CaptureFieldKeys.BIRTH_DATE, CaptureDocumentKind.IDENTITY_CARD, today)
        val expWin = CaptureConsistency.window(CaptureFieldKeys.EXPIRY_DATE, CaptureDocumentKind.IDENTITY_CARD, today)
        val (surname, given) = parseNames(l1.substring(5, 36))
        var doc = MRZRepair.checked(l2.substring(0, 9), l2[9], MRZRepair.FieldContent.ALPHANUMERIC)
        val birth = MRZRepair.checked(l2.substring(13, 19), l2[19], MRZRepair.FieldContent.NUMERIC)
        val expiry = MRZRepair.checked(l2.substring(21, 27), l2[27], MRZRepair.FieldContent.NUMERIC)
        val optional = MRZRepair.fillers(l2.substring(28, 35))
        val composite = doc.value + doc.check + birth.value + birth.check + expiry.value + expiry.check + optional
        val compositeValid = checkDigit(composite) == MRZRepair.checkValue(l2[35])
        if (!compositeValid) doc = doc.unrepaired
        return Result(
            format = Format.TD2,
            documentCode = cleanFiller(MRZRepair.letters(l1.substring(0, 2))),
            issuingCountry = cleanFiller(MRZRepair.letters(l1.substring(2, 5))),
            documentNumber = cleanFiller(doc.value),
            nationality = cleanFiller(MRZRepair.letters(l2.substring(10, 13))),
            birthDate = dayFromYYMMDD(birth.value, birthWin),
            sex = sexValue(l2[20]),
            expiryDate = dayFromYYMMDD(expiry.value, expWin),
            surname = surname,
            givenNames = given,
            optionalData = cleanFiller(optional),
            documentNumberValid = doc.valid,
            birthDateValid = birth.valid,
            expiryDateValid = expiry.valid,
            compositeValid = compositeValid,
        )
    }

    private fun parseTd1(l1: String, l2: String, l3: String, today: CalendarDay): Result? {
        if (l1[0] !in "IAC") return null
        val birthWin = CaptureConsistency.window(CaptureFieldKeys.BIRTH_DATE, CaptureDocumentKind.IDENTITY_CARD, today)
        val expWin = CaptureConsistency.window(CaptureFieldKeys.EXPIRY_DATE, CaptureDocumentKind.IDENTITY_CARD, today)
        var upperOptional = MRZRepair.fillers(l1.substring(15, 30))
        val filler = upperOptional.indexOf('<')
        var doc: MRZRepair.CheckedField
        val docPart: (MRZRepair.CheckedField, String) -> String
        if (l1[14] == '<' && filler > 0) {
            val extended = upperOptional.substring(0, filler)
            val rest = upperOptional.substring(filler)
            doc = MRZRepair.checked(
                l1.substring(5, 14) + extended.dropLast(1),
                extended.lastOrNull() ?: '<',
                MRZRepair.FieldContent.ALPHANUMERIC,
            )
            docPart = { f, _ -> "${f.value.take(9)}<${f.value.drop(9)}${f.check}$rest" }
            upperOptional = ""
        } else {
            doc = MRZRepair.checked(l1.substring(5, 14), l1[14], MRZRepair.FieldContent.ALPHANUMERIC)
            docPart = { f, opt -> "${f.value}${f.check}$opt" }
        }
        val birth = MRZRepair.checked(l2.substring(0, 6), l2[6], MRZRepair.FieldContent.NUMERIC)
        val expiry = MRZRepair.checked(l2.substring(8, 14), l2[14], MRZRepair.FieldContent.NUMERIC)
        val lowerOptional = MRZRepair.fillers(l2.substring(18, 29))
        val composite = docPart(doc, upperOptional) + birth.value + birth.check +
            expiry.value + expiry.check + lowerOptional
        val compositeValid = checkDigit(composite) == MRZRepair.checkValue(l2[29])
        if (!compositeValid) doc = doc.unrepaired
        val (surname, given) = parseNames(l3)
        return Result(
            format = Format.TD1,
            documentCode = cleanFiller(MRZRepair.letters(l1.substring(0, 2))),
            issuingCountry = cleanFiller(MRZRepair.letters(l1.substring(2, 5))),
            documentNumber = cleanFiller(doc.value),
            nationality = cleanFiller(MRZRepair.letters(l2.substring(15, 18))),
            birthDate = dayFromYYMMDD(birth.value, birthWin),
            sex = sexValue(l2[7]),
            expiryDate = dayFromYYMMDD(expiry.value, expWin),
            surname = surname,
            givenNames = given,
            optionalData = cleanFiller(docPart(doc, upperOptional).drop(10) + lowerOptional),
            documentNumberValid = doc.valid,
            birthDateValid = birth.valid,
            expiryDateValid = expiry.valid,
            compositeValid = compositeValid,
        )
    }

    private fun parseNames(field: String): Pair<String, String> {
        val parts = MRZRepair.letters(MRZRepair.fillers(field)).split("<<")
        val surname = parts.firstOrNull()?.let(::cleanFiller) ?: ""
        val given = parts.drop(1).joinToString(" ")
        return surname to cleanFiller(given)
    }

    private fun cleanFiller(text: String): String =
        text.replace('<', ' ').split(' ').filter { it.isNotEmpty() }.joinToString(" ")

    private fun sexValue(ch: Char): String? = if (ch == 'M' || ch == 'F') ch.toString() else null

    private fun dayFromYYMMDD(value: String, window: DateWindow): CalendarDay? {
        if (value.length != YYMMDD_LEN || value.any { it !in '0'..'9' }) return null
        val yy = value.substring(0, 2).toIntOrNull() ?: return null
        val mm = value.substring(2, 4).toIntOrNull() ?: return null
        val dd = value.substring(4, 6).toIntOrNull() ?: return null
        return window.resolveTwoDigitYear(yy, mm, dd)
    }
}
