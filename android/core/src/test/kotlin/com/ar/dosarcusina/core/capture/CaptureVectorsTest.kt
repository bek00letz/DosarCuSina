package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.text.Built
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.values.RomanianNumber
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.core.values.VectorFolder
import com.ar.dosarcusina.core.values.bool
import com.ar.dosarcusina.core.values.text
import com.ar.dosarcusina.core.values.textOrNull
import com.ar.dosarcusina.core.values.texts
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import java.time.Instant

/** The iPhone app's answers for capture, in shared/test-vectors/capture/. */
internal val CaptureVectors = VectorFolder(
    folderName = "capture",
    files = setOf(
        "mrz",
        "fields",
        "layout",
        "classifier",
        "identity",
        "bills-contracts-policies",
        "lessons-and-arbiter",
        "analyzer",
    ),
    writtenBy = "the iOS CaptureVectorsTests with TEST_RUNNER_CAPTURE_VECTORS_WRITE=1",
)

private val referenceToday = CalendarDay(2026, 11, 2)
private val referenceInstant: Instant = referenceToday.noon(DosarCalendar.zone())

class CaptureVectorsTest {
    @Test
    fun everyCommittedVectorFileIsTested() {
        val present = CaptureVectors.folder.listFiles()
            ?.filter { it.isFile && it.extension == "json" }
            ?.mapTo(mutableSetOf()) { it.nameWithoutExtension }
            .orEmpty()
        assertEquals(CaptureVectors.files, present)
    }

    @TestFactory
    fun mrz(): List<DynamicTest> = CaptureVectors.tests("mrz", { it.text("id") }) { case ->
        val parsed = MRZParser.parse(case.text("text"), referenceInstant)
        val expected = case["result"]
        if (expected == null || expected is JsonNull) {
            assertNull(parsed)
        } else {
            val exp = expected.jsonObject
            assertNotNull(parsed)
            val actual = parsed!!
            assertEquals(exp.bool("allChecksValid"), actual.allChecksValid)
            assertEquals(exp.textOrNull("birthDate"), actual.birthDate?.isoString)
            assertEquals(exp.bool("birthDateValid"), actual.birthDateValid)
            assertEquals(exp.bool("compositeValid"), actual.compositeValid)
            assertEquals(exp.text("documentCode"), actual.documentCode)
            assertEquals(exp.text("documentNumber"), actual.documentNumber)
            assertEquals(exp.bool("documentNumberValid"), actual.documentNumberValid)
            assertEquals(exp.textOrNull("expiryDate"), actual.expiryDate?.isoString)
            assertEquals(exp.bool("expiryDateValid"), actual.expiryDateValid)
            assertEquals(exp.text("format"), actual.format.raw)
            assertEquals(exp.text("givenNames"), actual.givenNames)
            assertEquals(exp.text("issuingCountry"), actual.issuingCountry)
            assertEquals(exp.text("nationality"), actual.nationality)
            assertEquals(exp.text("optionalData"), actual.optionalData)
            assertEquals(exp.textOrNull("sex"), actual.sex)
            assertEquals(exp.text("surname"), actual.surname)
        }
    }

    @Test
    fun fields() {
        val c = CaptureVectors.cases("fields").single()
        val window = DateWindow.around(referenceToday)
        val cues = CaptureDocumentKind.BANK_CARD.profile.cardNumberCues!!
        for (item in c.getValue("cardCues").jsonArray.map { it.jsonObject }) {
            val expanded = Built.expand(item.text("text"))
            val actual = when (CardNumberCues.evidence(cues, CaptureText(expanded))) {
                CardNumberCues.Evidence.NO_NUMBER -> "noNumber"
                CardNumberCues.Evidence.BARE -> "bare"
                CardNumberCues.Evidence.WITH_CUES -> "withCues"
            }
            assertEquals(item.text("evidence"), actual, item.text("id"))
        }
        verifyCnpCuiDatesPlatesVins(c, window)
    }

    @Test
    fun layout() {
        val c = CaptureVectors.cases("layout").single()
        val fragments = listOf(
            RecognizedLine("12", TextBox(0.1, 0.1, 0.04, 0.03)),
            RecognizedLine("03", TextBox(0.16, 0.1, 0.04, 0.03)),
            RecognizedLine("2025", TextBox(0.22, 0.1, 0.07, 0.03)),
            RecognizedLine("Prenume", TextBox(0.1, 0.2, 0.15, 0.03)),
            RecognizedLine("Given names", TextBox(0.1, 0.235, 0.18, 0.025)),
            RecognizedLine("CORINA", TextBox(0.1, 0.28, 0.14, 0.03)),
            RecognizedLine("IOANA", TextBox(0.1, 0.32, 0.12, 0.03)),
            RecognizedLine("Total", TextBox(0.55, 0.2, 0.1, 0.03)),
            RecognizedLine("125,00 lei", TextBox(0.72, 0.2, 0.18, 0.03)),
        )
        val arranged = TextLayout.arrange(fragments)
        assertEquals(c.texts("arrangedLines"), arranged.map { it.text })
        assertEquals(c.texts("rowJoinedLines"), CaptureText(listOf(arranged)).joiningRows().original)
        for (item in c.getValue("composites").jsonArray.map { it.jsonObject }) {
            val model = CaptureCatalog.builtIn.compositeShape(item.text("shape"))
            val parts = model.parts(item.text("input"))
            assertEquals(item.textOrNull("series"), parts?.series, item.text("id"))
            assertEquals(item.textOrNull("number"), parts?.number, item.text("id"))
            assertEquals(item.text("normalized"), model.normalized(item.text("input")), item.text("id"))
        }
    }

    @TestFactory
    fun classifier(): List<DynamicTest> = CaptureVectors.tests("classifier", { it.text("id") }) { case ->
        val text = case.text("text")
        val mrz = MRZParser.parse(text, referenceInstant)
        val res = DocumentClassifier.classify(CaptureText(text), mrz)
        assertEquals(case.text("kind"), res.kind.raw)
        assertEquals(case.getValue("confidence").let { (it as JsonPrimitive).double }, res.confidence, 1e-4)
    }

    @TestFactory
    fun identity(): List<DynamicTest> = CaptureVectors.tests("identity", { it.text("id") }) { case ->
        val text = case.text("text")
        val analysis = CaptureAnalyzer().analyze(text, referenceAt = referenceInstant)
        assertEquals(case.text("kind"), analysis.kind.raw)
        val mask = CaptureCardMask(analysis.kind, analysis.fields.map { it.key to it.value })
        val isPhoneOnly = PhoneOnlyReading.mayBeOne(listOf(analysis.kind), text, mask)
        assertEquals(case.bool("isPhoneOnly"), isPhoneOnly)
        assertFieldsMatch(case.getValue("fields").jsonArray, analysis.fields)
    }

    @TestFactory
    fun billsContractsPolicies(): List<DynamicTest> =
        CaptureVectors.tests("bills-contracts-policies", { it.text("id") }) { case ->
            val id = case.text("id")
            val forced = if (id == "pad-policy") CaptureDocumentKind.INSURANCE_POLICY else null
            val analysis = CaptureAnalyzer.standard()
                .analyze(case.text("text"), referenceAt = referenceInstant, asKind = forced)
            assertEquals(case.text("kind"), analysis.kind.raw)
            assertFieldsMatch(case.getValue("fields").jsonArray, analysis.fields)
        }

    @Test
    fun lessonsAndArbiter() {
        val c = CaptureVectors.cases("lessons-and-arbiter").single()
        val bill = """
            ENGIE Romania S.A.
            CUI: RO12345674
            FACTURĂ GAZE NATURALE
            Data emiterii: 01.11.2026
            Ultima zi de plată: 15.12.2026
            Următoarea citire: 20.12.2026
            Cod client: 1000000000
            Total de plată: 123,45 lei
        """.trimIndent()
        val due = CaptureValue.Day(CalendarDay(2026, 12, 15))
        val source = CaptureReadingSource(
            text = bill, pages = emptyList(), barcodes = emptyList(), referenceAt = referenceInstant,
            modelFields = emptyList(), aiFields = null, isSinglePhoto = false, lessons = LessonBook.EMPTY,
        )
        val saved = CaptureLessonLearner.Saved(
            kind = CaptureDocumentKind.UTILITY_INVOICE,
            values = mapOf(CaptureFieldKeys.DUE_DATE to due),
            household = setOf("exemplu"),
        )
        val outcome = CaptureLessonLearner.lessons(source, saved, CaptureAnalyzer.standard())!!
        val lesson = CaptureLesson(
            IssuerKey("cui:12345674"),
            CaptureDocumentKind.UTILITY_INVOICE,
            CaptureFieldKeys.DUE_DATE,
            "Ultima zi de plată",
        )
        assertEquals(c.text("lessonId"), lesson.id.toString())
        assertEquals(c.text("issuer"), outcome.issuer.rawValue)
        verifySecondOpinionAndAdmits(c, due, outcome)
    }

    @Test
    fun analyzerVectorCore() {
        val c = CaptureVectors.cases("analyzer").single()
        val resolver = CaptureComponentResolving { desc ->
            if (RomanianText.fold(desc).contains("placute frana fata")) "brakes.padsFront" else null
        }
        val analysis = CaptureAnalyzer.standard(resolver).analyze(c.text("serviceText"), referenceAt = referenceInstant)
        assertEquals(c.text("serviceKind"), analysis.kind.raw)
        assertFieldsMatch(c.getValue("serviceFields").jsonArray, analysis.fields)
        assertNull(CaptureRouter.route(analysis.kind, analysis.kindConfidence, analysis.fields).reminder)

        val questions = ModelQuestions(CaptureDocumentKind.SERVICE_INVOICE, ModelQuestions.Reader.PAGE)
        val mapped = ModelAnswerMapper.fields(
            fromAnswer = c.getValue("modelAnswer"),
            asked = questions,
            recognizedText = c.text("serviceText"),
            today = referenceToday,
            resolver = resolver,
        )
        assertFieldsMatch(c.getValue("modelMappedFields").jsonArray, mapped)
    }
}

private fun verifyCnpCuiDatesPlatesVins(c: JsonObject, window: DateWindow) {
    for (item in c.getValue("cnps").jsonArray.map { it.jsonObject }) {
        val cnp = item.text("cnp")
        assertEquals(item.bool("valid"), RomanianFieldExtractor.isValidCNP(cnp), cnp)
        assertEquals(item.textOrNull("birthDate"), RomanianFieldExtractor.birthDate(cnp)?.isoString, cnp)
        assertEquals(item.textOrNull("sex"), RomanianFieldExtractor.sex(cnp), cnp)
    }
    for (item in c.getValue("cuis").jsonArray.map { it.jsonObject }) {
        assertEquals(item.bool("valid"), RomanianFieldExtractor.isValidCUI(item.text("cui")), item.text("cui"))
    }
    for (item in c.getValue("dates").jsonArray.map { it.jsonObject }) {
        val found = RomanianFieldExtractor.dates(RomanianText.fold(item.text("line")), 0, window)
        assertEquals(item.texts("days"), found.map { it.day.isoString }, item.text("line"))
    }
    for (item in c.getValue("plates").jsonArray.map { it.jsonObject }) {
        val actual = RomanianFieldExtractor.licensePlate(CaptureText(item.text("line")))?.first
        assertEquals(item.textOrNull("plate"), actual)
    }
    for (item in c.getValue("vins").jsonArray.map { it.jsonObject }) {
        val found = RomanianFieldExtractor.vin(CaptureText("Serie sasiu: ${item.text("input")}"))
        assertEquals(item.textOrNull("value"), found?.value)
        assertEquals(item.bool("checksumValid"), found?.checksumValid ?: false)
    }
}

private fun verifySecondOpinionAndAdmits(
    c: JsonObject,
    due: CaptureValue,
    outcome: CaptureLessonLearner.Outcome,
) {
    val expLearned = c.getValue("learned").jsonArray.map { it.jsonObject }
    assertEquals(expLearned.size, outcome.learned.size)
    expLearned.zip(outcome.learned).forEach { (e, a) ->
        assertEquals(e.text("id"), a.id.toString())
        assertEquals(e.text("issuer"), a.issuer.rawValue)
        assertEquals(e.text("kind"), a.kind.raw)
        assertEquals(e.text("field"), a.field)
        assertEquals(e.text("label"), a.label)
    }
    val phone = listOf(
        CaptureField(
            CaptureFieldKeys.PROVIDER, CaptureValue.Text("ENGIE Romania"), 0.95, null, CaptureTier.DETERMINISTIC,
        ),
        CaptureField(
            CaptureFieldKeys.DUE_DATE,
            CaptureValue.Day(CalendarDay(2026, 12, 20)),
            0.45,
            "Următoarea citire: 20.12.2026",
            CaptureTier.HEURISTIC,
        ),
        CaptureField(
            CaptureFieldKeys.PROVIDER_TAX_ID,
            CaptureValue.Text("RO12345674"),
            0.97,
            "CUI: RO12345674",
            CaptureTier.DETERMINISTIC,
        ),
    )
    val ai = listOf(
        CaptureField(CaptureFieldKeys.DUE_DATE, due, 0.8, null, CaptureTier.CLOUD_MODEL),
        CaptureField(
            CaptureFieldKeys.PROVIDER_TAX_ID, CaptureValue.Text("99999999"), 0.8, null, CaptureTier.CLOUD_MODEL,
        ),
    )
    val so = ReadingArbiter.secondOpinion(phone, ai)
    assertFieldsMatch(c.getValue("secondOpinionFields").jsonArray, so.fields)
    val expAlts = c.getValue("secondOpinionAlternatives").jsonArray.map { it.jsonObject }
    assertEquals(expAlts.size, so.alternatives.size)
    expAlts.zip(so.alternatives).forEach { (e, a) ->
        assertEquals(e.text("key"), a.key)
        assertValueMatches(e.getValue("value").jsonObject, a.alternative.value)
    }
    verifyAdmitsLearned(c)
}

private fun verifyAdmitsLearned(c: JsonObject) {
    val f1 = CaptureField(
        CaptureFieldKeys.TOTAL,
        CaptureValue.MoneyValue(Money(RomanianNumber.canonical("100")!!, "RON")),
        0.85,
        "Suma x: 100 lei",
        CaptureTier.HEURISTIC,
    )
    val f2 = CaptureField(
        CaptureFieldKeys.TOTAL,
        CaptureValue.MoneyValue(Money(RomanianNumber.canonical("123.45")!!, "RON")),
        0.8,
        "Total de plată: 123,45 lei",
        CaptureTier.HEURISTIC,
    )
    val admitted = ReadingArbiter.admitsLearned(
        f1,
        f2,
        CaptureDocumentKind.UTILITY_INVOICE.profile.wordingsOf(CaptureFieldKeys.TOTAL),
    )
    assertEquals(c.bool("admitsLearnedOverOwnLabel"), admitted)
}

internal fun assertFieldsMatch(expected: JsonArray, actual: List<CaptureField>) {
    val expList = expected.map { it.jsonObject }
    val actSorted = actual.sortedBy { it.key }
    assertEquals(expList.map { it.text("key") }, actSorted.map { it.key }, "field keys differ")
    expList.zip(actSorted).forEach { (e, a) ->
        assertEquals(e.getValue("confidence").let { (it as JsonPrimitive).double }, a.confidence, 1e-4, a.key)
        assertEquals(e.bool("needsCheck"), a.needsCheck, a.key)
        assertEquals(e.text("tier"), a.tier.raw, a.key)
        assertValueMatches(e.getValue("value").jsonObject, a.value, a.key)
    }
}

internal fun assertValueMatches(expected: JsonObject, actual: CaptureValue, label: String = "") {
    when (expected.text("type")) {
        "text" -> assertEquals(expected.text("value"), (actual as CaptureValue.Text).value, label)
        "day" -> assertEquals(expected.text("value"), (actual as CaptureValue.Day).value.isoString, label)
        "number" -> {
            val expectedNum = RomanianNumber.canonical(expected.text("value"))!!
            assertEquals(0, expectedNum.compareTo((actual as CaptureValue.NumberValue).value), label)
        }
        "money" -> {
            val m = (actual as CaptureValue.MoneyValue).value
            assertEquals(expected.text("currency"), m.currency, label)
            assertEquals(0, RomanianNumber.canonical(expected.text("amount"))!!.compareTo(m.amount), label)
        }
        "metric" -> {
            val mt = actual as CaptureValue.Metric
            assertEquals(expected.text("unit"), mt.unit.key, label)
            assertEquals(0, RomanianNumber.canonical(expected.text("value"))!!.compareTo(mt.value), label)
        }
        "lineItems" -> {
            val expItems = expected.getValue("items").jsonArray.map { it.jsonObject }
            val actItems = (actual as CaptureValue.LineItems).items
            assertEquals(expItems.size, actItems.size, "$label items size")
            expItems.zip(actItems).forEach { (ei, ai) ->
                assertEquals(ei.text("description"), ai.description, label)
                assertEquals(ei.textOrNull("componentKey"), ai.componentKey, label)
                assertEquals(ei.bool("isLabour"), ai.isLabour, label)
                val eq = ei.textOrNull("quantity")?.let { RomanianNumber.canonical(it) }
                if (eq == null) assertNull(ai.quantity, label) else assertEquals(0, eq.compareTo(ai.quantity), label)
                val ea = ei["amount"]?.takeUnless { it is JsonNull }?.jsonObject
                if (ea == null) {
                    assertNull(ai.amount, label)
                } else {
                    assertValueMatches(ea, CaptureValue.MoneyValue(ai.amount!!), label)
                }
            }
        }
    }
}
