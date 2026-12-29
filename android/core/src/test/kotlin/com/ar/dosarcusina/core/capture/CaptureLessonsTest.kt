package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.bool
import com.ar.dosarcusina.core.values.text
import com.ar.dosarcusina.core.values.textOrNull
import com.ar.dosarcusina.core.values.texts
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import java.util.UUID

/**
 * What lessons answer, the same as on the iPhone: every case of `lessons-and-arbiter.json` that the iOS
 * `CaptureVectorsTests` writes about them. Placeholder firms, codes and names only.
 */
class CaptureLessonsTest {
    private val issuer = IssuerKey("cui:12345674")
    private val bill = CaptureDocumentKind.UTILITY_INVOICE
    private val at = CalendarDay(2026, 11, 2).noon(DosarCalendar.zone())

    /** One test per answer in the list [name], called by [label]. */
    private fun answers(name: String, label: (JsonObject) -> String, check: (JsonObject) -> Unit): List<DynamicTest> =
        list(CaptureVectors.cases("lessons-and-arbiter").single(), name)
            .map { case -> DynamicTest.dynamicTest("$name: ${label(case)}") { check(case) } }

    private fun list(case: JsonObject, name: String): List<JsonObject> =
        case.getValue(name).jsonArray.map { it.jsonObject }

    private fun lesson(row: JsonObject) = CaptureLesson(issuer, bill, row.text("field"), row.text("label"))

    private fun lessons(case: JsonObject, name: String): List<CaptureLesson> = list(case, name).map(::lesson)

    private fun day(iso: String): CalendarDay = checkNotNull(CalendarDay.parse(iso)) { iso }

    @TestFactory
    fun ofTheLessonsKeptTheNewerStands(): List<DynamicTest> = answers("standing", { it.text("id") }) { case ->
        val kept = list(case, "kept")
        for (row in kept) assertEquals(row.text("id"), lesson(row).id.toString())
        val ordered = LessonBook.inOrder(
            kept,
            learnedAt = { day(it.text("learnedOn")).noon(DosarCalendar.zone()) },
            id = { UUID.fromString(it.text("id")) },
        )
        assertEquals(lessons(case, "standing"), LessonBook(ordered.map(::lesson)).standing(issuer, bill))
    }

    @TestFactory
    fun whatASavedPaperTeaches(): List<DynamicTest> = answers("papers", { it.text("id") }) { case ->
        val saved = case.getValue("saved").jsonObject
            .mapValues { (_, iso) -> CaptureValue.Day(day(iso.jsonPrimitive.content)) }
        val outcome = CaptureLessonLearner.lessons(
            CaptureReadingSource(
                text = case.text("text"), pages = emptyList(), barcodes = emptyList(), referenceAt = at,
                modelFields = emptyList(), aiFields = null, isSinglePhoto = false,
                lessons = LessonBook(lessons(case, "known")),
            ),
            CaptureLessonLearner.Saved(bill, saved),
        )
        assertEquals(lessons(case, "learned"), outcome?.learned.orEmpty())
        assertEquals(lessons(case, "forgotten"), outcome?.forgotten.orEmpty())
    }

    @TestFactory
    fun whoIssuedAPaper(): List<DynamicTest> = answers("issuers", { it.text("id") }) { case ->
        val kind = checkNotNull(CaptureDocumentKind.ofRaw(case.text("kind")))
        assertEquals(case.textOrNull("issuer"), IssuerKey.read(CaptureText(case.text("text")), kind)?.rawValue)
    }

    @TestFactory
    fun aTextAsItsFieldKeepsIt(): List<DynamicTest> = answers("checked", { it.text("text") }) { case ->
        assertEquals(case.textOrNull("value"), CaptureFieldRules.checked(case.text("field"), case.text("text")))
    }

    @TestFactory
    fun aValueUnderALearnedLabelPassesItsFieldsOwnCheck(): List<DynamicTest> =
        answers("readings", { "${it.text("label")} ${it.textOrNull("value")}" }) { case ->
            val read = CaptureAnalyzer.standard().learning(LessonBook(listOf(lesson(case))))
                .analyze(case.text("text"), referenceAt = at, asKind = bill)
            assertEquals(case.textOrNull("value"), read.learnedValues[case.text("field")]?.text)
        }

    @TestFactory
    fun whatIsShapedLikeALabel(): List<DynamicTest> = answers("labels", { "„${it.text("label")}”" }) { case ->
        assertEquals(case.bool("isLabel"), CaptureLessonLearner.isLabelShaped(case.text("label")))
    }

    @TestFactory
    fun theCustomersNamesAsABillPrintsThem(): List<DynamicTest> = answers("customers", { it.text("id") }) { case ->
        val names = CaptureLessonLearner.buyerBlockNames(CaptureText(case.text("text")), bill)
        assertEquals(case.texts("names"), names.sorted())
    }
}
