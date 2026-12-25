package com.ar.dosarcusina.ui.drafts

import com.ar.dosarcusina.app.drafts.DraftCodec
import com.ar.dosarcusina.app.drafts.DraftKept
import com.ar.dosarcusina.app.drafts.DraftReader
import com.ar.dosarcusina.app.drafts.draftWords
import com.ar.dosarcusina.archive.v3.RecurrenceRule
import com.ar.dosarcusina.archive.v3.ReminderProfile
import com.ar.dosarcusina.store.obligations.DeadlineChoice
import com.ar.dosarcusina.store.obligations.DeadlineEdit
import com.ar.dosarcusina.ui.add.DeadlineDraft
import com.ar.dosarcusina.ui.ds.RepeatChoice
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val TITLE = "title"
private const val IMPORTANCE = "importance"
private const val DUE = "due"
private const val REPEATS = "repeats"
private const val REMINDERS = "reminders"
private const val REMINDER_MINUTE = "reminderMinute"

private fun importance(read: DraftReader): DeadlineChoice.Importance? =
    read.text(IMPORTANCE)?.let { raw -> DeadlineChoice.Importance.entries.firstOrNull { it.raw == raw } }

/**
 * What a deadline's „Editează” keeps in a draft, as the iOS app's `DeadlineEditDraft`: the deadline as
 * changed ([edit]), and as the sheet opened with it ([start]), so a draft put back later still lays only the
 * person's changes over what is stored then.
 */
data class DeadlineEditKept(val edit: DeadlineEdit, val start: DeadlineEdit) {
    /** As kept: a deadline holds no code; its name with card numbers masked, as a save masks it. */
    fun kept(): DraftKept<DeadlineEditKept> = DraftKept(copy(edit = edit.copy(title = draftWords(edit.title))))

    /**
     * The draft put back in a sheet that opened with [opened]: what the deadline is, and never the person's
     * to type (whose it is, whether it closes when done), is as the sheet found it now.
     */
    fun puttingBack(opened: DeadlineEdit): DeadlineEditKept = DeadlineEditKept(over(edit, opened), over(start, opened))

    private fun over(kept: DeadlineEdit, opened: DeadlineEdit): DeadlineEdit = kept.copy(
        importance = if (opened.importance == null) null else kept.importance ?: opened.importance,
        isPersonsOwn = opened.isPersonsOwn,
        closesWhenDone = opened.closesWhenDone,
    )

    companion object {
        private const val EDIT = "edit"
        private const val START = "start"

        private fun json(edit: DeadlineEdit): JsonObject = buildJsonObject {
            put(TITLE, edit.title)
            put(IMPORTANCE, edit.importance?.raw)
            put(DUE, edit.dueDay.isoString)
            put(REPEATS, RecurrenceRule.codec.encode(edit.recurrence))
            put(REMINDERS, ReminderProfile.codec.encode(edit.reminders))
            put(REMINDER_MINUTE, edit.reminderMinuteOfDay)
        }

        /** None without a day or its reminders, which no default stands for. */
        private fun edit(read: DraftReader): DeadlineEdit? {
            val due = read.day(DUE) ?: return null
            val reminders = read.value(REMINDERS, ReminderProfile.codec) ?: return null
            return DeadlineEdit(
                title = read.text(TITLE).orEmpty(),
                importance = importance(read),
                dueDay = due,
                recurrence = read.value(REPEATS, RecurrenceRule.codec) ?: RecurrenceRule.None,
                reminders = reminders,
                reminderMinuteOfDay = read.int(REMINDER_MINUTE),
                isPersonsOwn = false,
            )
        }

        val codec = DraftCodec<DeadlineEditKept>(
            write = { draft ->
                buildJsonObject {
                    put(EDIT, json(draft.edit))
                    put(START, json(draft.start))
                }
            },
            read = { read ->
                val edited = read.child(EDIT)?.let { edit(it) }
                val start = read.child(START)?.let { edit(it) }
                if (edited == null || start == null) null else DeadlineEditKept(edited, start)
            },
        )
    }
}

/**
 * What a new deadline's form keeps in a draft, as the iOS app's `DeadlineFormDraft`: which deadline was
 * chosen and everything typed for it, which is the form's own value.
 */
object DeadlineFormKept {
    private const val BLUEPRINT = "blueprint"

    /** As kept: a deadline holds no code; its name with card numbers masked, as a save masks it. */
    fun kept(draft: DeadlineDraft): DraftKept<DeadlineDraft> = DraftKept(draft.copy(title = draftWords(draft.title)))

    val codec = DraftCodec<DeadlineDraft>(
        write = { draft ->
            buildJsonObject {
                put(BLUEPRINT, draft.blueprintKey)
                put(TITLE, draft.title)
                put(IMPORTANCE, draft.importance.raw)
                put(DUE, draft.dueDay?.isoString)
                put(REPEATS, RecurrenceRule.codec.encode(draft.repeatChoice.rule))
                put(REMINDERS, ReminderProfile.codec.encode(draft.reminders))
                put(REMINDER_MINUTE, draft.reminderMinuteOfDay)
            }
        },
        read = { read ->
            val usual = DeadlineDraft()
            val importance = importance(read) ?: usual.importance
            DeadlineDraft(
                blueprintKey = read.text(BLUEPRINT),
                title = read.text(TITLE).orEmpty(),
                dueDay = read.day(DUE),
                repeatChoice = read.value(REPEATS, RecurrenceRule.codec)?.let { RepeatChoice.fromRule(it) }
                    ?: usual.repeatChoice,
                importance = importance,
                reminders = read.value(REMINDERS, ReminderProfile.codec) ?: DeadlineChoice.reminders(importance),
                reminderMinuteOfDay = read.int(REMINDER_MINUTE),
            )
        },
    )
}
