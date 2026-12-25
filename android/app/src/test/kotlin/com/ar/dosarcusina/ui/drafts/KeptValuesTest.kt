package com.ar.dosarcusina.ui.drafts

import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.archive.v3.RecurrenceRule
import com.ar.dosarcusina.archive.v3.ReminderProfile
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.deadlines.CompletionKind
import com.ar.dosarcusina.core.readings.ReadingSource
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.JsonCodec
import com.ar.dosarcusina.core.values.MachineText
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.store.history.VisitDraft
import com.ar.dosarcusina.store.obligations.DeadlineChoice
import com.ar.dosarcusina.store.obligations.DeadlineEdit
import com.ar.dosarcusina.store.schema.Provider
import com.ar.dosarcusina.store.sections.SectionEditStart
import com.ar.dosarcusina.ui.add.DeadlineDraft
import com.ar.dosarcusina.ui.add.VisitProviderChoice
import com.ar.dosarcusina.ui.capture.ReadPaper
import com.ar.dosarcusina.ui.dosar.VisitProviderTyped
import com.ar.dosarcusina.ui.ds.RepeatAnchor
import com.ar.dosarcusina.ui.ds.RepeatChoice
import com.ar.dosarcusina.ui.upcoming.CompletionDraft
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/**
 * What each form's draft holds: never a code, card numbers masked, and everything else back as it was
 * typed. One of each form is pinned as its first version wrote it: never edit those to make a change pass,
 * since a value a form gains is read with a default. As the iOS app's `OldDraftsTests`.
 */
class KeptValuesTest {
    private val card = "4111 1111 1111 1111"

    /** [value] written as its draft's text and read again. */
    private fun <T> JsonCodec<T>.throughText(value: T): T? = opened(MachineText.json(encode(value)))

    private fun <T> JsonCodec<T>.opened(text: String): T? = decode(checkNotNull(MachineText.parseOrNull(text)))

    // A section's and a document's „Editează”

    private val fields = listOf(
        FieldDefinition(key = "note", label = "Observații", type = "text"),
        FieldDefinition(key = "pin", label = "PIN", type = "secret"),
        FieldDefinition(key = "iban", label = "IBAN", type = "iban"),
    )

    private fun section(values: Map<String, FieldValue>, start: Map<String, FieldValue> = emptyMap()) = SectionEditKept(
        name = "Card $card",
        values = FieldValues(values),
        notes = "Nota $card",
        start = SectionEditStart("Card", FieldValues(start), null),
    )

    @Test
    fun `a section's draft never holds a code, typed or sealed, and says one was left out`() {
        val sealed = FieldValue.Text("sealed:v1:AAAA")
        val typed = section(mapOf("pin" to FieldValue.Text("0000"), "note" to FieldValue.Text("ok"))).kept(fields)
        assertTrue(typed.leftOutCode)
        assertEquals(setOf("note"), typed.value.values.storage.keys)
        assertFalse("0000" in MachineText.json(SectionEditKept.codec.encode(typed.value)))

        val untouched = section(mapOf("pin" to sealed), mapOf("pin" to sealed)).kept(fields)
        assertFalse(untouched.leftOutCode, "the code that was there already isn't one to type again")
        assertFalse("sealed" in MachineText.json(SectionEditKept.codec.encode(untouched.value)))
    }

    @Test
    fun `put back, a section's draft leaves the codes the form holds`() {
        val sealed = FieldValue.Text("sealed:v1:AAAA")
        val opened = SectionEditStart("Card", FieldValues(mapOf("pin" to sealed)), null)
        val draft = section(mapOf("pin" to sealed, "note" to FieldValue.Text("ok")), mapOf("pin" to sealed))
        val back = draft.kept(fields).value.puttingBack(opened, fields)
        assertEquals(mapOf("pin" to sealed, "note" to FieldValue.Text("ok")), back.values.storage)
        assertEquals(sealed, back.start.values["pin"])
    }

    @Test
    fun `a card number is masked in every form's words`() {
        val note = FieldValue.Text("card $card")
        val section = section(mapOf("note" to note)).kept(fields).value
        val visit = VisitKept.of(
            VisitDraft(Instant.EPOCH, extras = listOf(VisitDraft.Extra("Plată $card")), note = card, reference = card),
            VisitProviderTyped(VisitProviderChoice.NewNamed, "Service $card"),
            null,
        ).kept().value
        val done = CompletionKept.of(completion.copy(note = "Plătit cu $card"), null).kept().value
        val deadline = DeadlineFormKept.kept(DeadlineDraft(title = "Rata $card")).value
        val edit = DeadlineEditKept(edit.copy(title = "Rata $card"), edit).kept().value
        val written = listOf(
            SectionEditKept.codec.encode(section),
            VisitKept.codec.encode(visit),
            CompletionKept.codec.encode(done),
            DeadlineFormKept.codec.encode(deadline),
            DeadlineEditKept.codec.encode(edit),
        ).map { MachineText.json(it) }
        for (text in written) assertFalse("1111 1111" in text, text)
    }

    @Test
    fun `a section's „Editează” opens as its first version kept it`() {
        val draft = SectionEditKept.codec.opened(
            """
            {"name":"VW Golf 2018","notes":"Cheia de rezervă e acasă",
             "start":{"name":"VW Golf","notes":"Cheia","values":{"vehicle.plate":{"type":"text","value":"B-123-ABC"}}},
             "values":{"a":{"type":"number","value":90000},"b":{"amount":"450.50","currency":"RON","type":"money"},
                       "c":{"type":"date","value":"2027-05-14"},"d":{"type":"bool","value":true}}}
            """,
        )
        val values = mapOf(
            "a" to FieldValue.Number(90_000.0),
            "b" to FieldValue.Amount(Money(BigDecimal("450.5"))),
            "c" to FieldValue.Day(CalendarDay(2027, 5, 14)),
            "d" to FieldValue.Toggle(true),
        )
        val start = SectionEditStart(
            "VW Golf", FieldValues(mapOf("vehicle.plate" to FieldValue.Text("B-123-ABC"))), "Cheia",
        )
        val expected = SectionEditKept("VW Golf 2018", FieldValues(values), "Cheia de rezervă e acasă", start)
        assertEquals(expected, draft)
        assertEquals(expected, SectionEditKept.codec.throughText(expected))
    }

    // Deadlines

    private val edit = DeadlineEdit(
        title = "Chirie",
        importance = DeadlineChoice.Importance.MONEY,
        dueDay = CalendarDay(2027, 1, 31),
        recurrence = RecurrenceRule.Interval(1, "month", "dueDate"),
        reminders = ReminderProfile(listOf(7, 1), "financial"),
        reminderMinuteOfDay = 540,
        isPersonsOwn = true,
    )

    @Test
    fun `a deadline's „Editează” opens as its first version kept it, over what the deadline is now`() {
        val draft = DeadlineEditKept.codec.opened(
            """
            {"edit":{"title":"Chirie","importance":"money","due":"2027-01-31",
                     "repeats":{"anchor":"dueDate","every":1,"type":"interval","unit":"month"},
                     "reminders":{"consequence":"financial","graceDays":0,"leadDays":[7,1]},"reminderMinute":540},
             "start":{"title":"Rata","importance":"money","due":"2027-01-15","repeats":{"type":"none"},
                      "reminders":{"consequence":"financial","graceDays":0,"leadDays":[7]}}}
            """,
        )
        val opened = edit.copy(title = "Rata", dueDay = CalendarDay(2027, 1, 15))
        val back = checkNotNull(draft).puttingBack(opened)
        assertEquals(edit, back.edit)
        assertEquals("Rata", back.start.title)
        assertEquals(RecurrenceRule.None, back.start.recurrence)
        assertTrue(back.start.isPersonsOwn)
        assertEquals(back, DeadlineEditKept.codec.throughText(back)?.puttingBack(opened))
    }

    @Test
    fun `a new deadline opens as its first version kept it`() {
        val draft = DeadlineFormKept.codec.opened(
            """
            {"blueprint":null,"title":"Schimb filtrul","importance":"reminder","due":"2027-03-01",
             "repeats":{"anchor":"completion","every":6,"type":"interval","unit":"month"},"reminderMinute":600}
            """,
        )
        val expected = DeadlineDraft(
            title = "Schimb filtrul",
            dueDay = CalendarDay(2027, 3, 1),
            repeatChoice = RepeatChoice(RepeatChoice.Frequency.MONTH, 6, RepeatAnchor.COMPLETION),
            importance = DeadlineChoice.Importance.REMINDER,
            reminders = DeadlineChoice.reminders(DeadlineChoice.Importance.REMINDER),
            reminderMinuteOfDay = 600,
        )
        assertEquals(expected, draft)
        assertEquals(expected, DeadlineFormKept.codec.throughText(expected))
    }

    // „Am rezolvat”

    private val completion = CompletionDraft(
        shape = CompletionKind.VEHICLE_SERVICE.shape,
        dueDay = CalendarDay(2027, 1, 31),
        recurrence = RecurrenceRule.None,
        doneDay = CalendarDay(2027, 1, 20),
    )

    @Test
    fun `„Am rezolvat” opens as its first version kept it, for the deadline as it is now`() {
        val draft = CompletionKept.codec.opened(
            """
            {"doneDay":"2027-01-18","amount":"120.5","currency":"EUR","reading":90000,"newEnd":"2028-01-31",
             "note":"La service","paper":{"kind":"serviceInvoice","keepsPhoto":false,"photoIsOnRequest":false}}
            """,
        )
        val back = checkNotNull(draft).puttingBack(completion)
        val expected = completion.copy(
            doneDay = CalendarDay(2027, 1, 18),
            costAmount = BigDecimal("120.5"),
            costCurrency = "EUR",
            counterReading = 90_000.0,
            newEndDay = CalendarDay(2028, 1, 31),
            note = "La service",
        )
        assertEquals(expected, back)
        assertEquals(draft, CompletionKept.codec.throughText(draft))
    }

    @Test
    fun `a paper read as a kind this version doesn't know comes back without its reading`() {
        val draft = CompletionKept.codec.opened("""{"note":"gata","paper":{"kind":"later kind","keepsPhoto":true}}""")
        assertEquals(PaperKept(read = null, keepsPhoto = true), draft?.paper)
        assertEquals(Money.DEFAULT_CURRENCY, draft?.currency)
        assertEquals(completion.doneDay, draft?.puttingBack(completion)?.doneDay)
    }

    // The visit form

    @Test
    fun `a visit comes back as it was typed, with who did it while they are in the binder`() {
        val firm = Provider(name = "Service Auto")
        val kind = CaptureDocumentKind.RCA_POLICY
        val draft = VisitDraft(
            date = Instant.parse("2026-12-20T10:00:00Z"),
            ticked = listOf("oil"),
            parts = mapOf("oil" to VisitDraft.Part(BigDecimal("250"), "5W-30")),
            extras = listOf(VisitDraft.Extra("Manoperă", BigDecimal("100"))),
            odometer = 90_000.0,
            odometerSource = ReadingSource.DOCUMENT,
            total = BigDecimal("350"),
            note = "Ulei schimbat",
            rating = 4,
            reference = "SRV-12",
        )
        val typed = VisitProviderTyped(VisitProviderChoice.Existing(firm))
        val kept = VisitKept.of(draft, typed, PaperKept(ReadPaper(kind, photoIsOnRequest = false), keepsPhoto = false))
        val back = checkNotNull(VisitKept.codec.throughText(kept))
        assertEquals(kept, back)
        assertEquals(draft, back.draft)
        assertEquals(typed, back.provider.puttingBack(listOf(firm)))
        assertEquals(VisitProviderChoice.None, back.provider.puttingBack(emptyList()).choice)
    }

    @Test
    fun `a visit kept before it had every value it has now still opens`() {
        val id = UUID.randomUUID()
        val visit = VisitKept.codec.opened(
            """{"date":"2026-12-20T10:00:00Z","note":"Ulei schimbat","provider":{"id":"$id"},"rating":"later form"}""",
        )
        assertEquals("Ulei schimbat", visit?.draft?.note)
        assertNull(visit?.draft?.rating)
        assertEquals(Money.DEFAULT_CURRENCY, visit?.draft?.currency)
        assertEquals(id, visit?.provider?.id)
        assertNull(visit?.paper)
    }
}
