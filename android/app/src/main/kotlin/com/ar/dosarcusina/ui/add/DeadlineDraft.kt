package com.ar.dosarcusina.ui.add

import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.archive.v3.ObligationBlueprint
import com.ar.dosarcusina.archive.v3.ReminderProfile
import com.ar.dosarcusina.catalog.RecurrenceEngine
import com.ar.dosarcusina.catalog.remindersFor
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.obligations.DeadlineChoice
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.keptBlueprints
import com.ar.dosarcusina.ui.ds.RepeatChoice

/** Pure draft state and validation for creating a deadline on a section (`DeadlineForm`). */
data class DeadlineDraft(
    val blueprintKey: String? = null,
    val title: String = "",
    val dueDay: CalendarDay? = null,
    val repeatChoice: RepeatChoice = RepeatChoice(RepeatChoice.Frequency.NEVER),
    val importance: DeadlineChoice.Importance = DeadlineChoice.Importance.LEGAL,
    val reminders: ReminderProfile = DeadlineChoice.reminders(DeadlineChoice.Importance.LEGAL),
    val reminderMinuteOfDay: Int? = null,
) {
    val isOwn: Boolean get() = blueprintKey == null

    fun selectingBlueprint(blueprint: ObligationBlueprint?, values: FieldValues, today: CalendarDay): DeadlineDraft =
        if (blueprint == null) {
            copy(blueprintKey = null, dueDay = null)
        } else {
            copy(
                blueprintKey = blueprint.key,
                dueDay = RecurrenceEngine.firstDue(blueprint, values, today),
            )
        }

    fun changingImportance(next: DeadlineChoice.Importance): DeadlineDraft {
        val nextProfile = DeadlineChoice.reminders(reminders, importance.kind, next.kind)
        return copy(importance = next, reminders = nextProfile)
    }

    fun togglingLeadDay(days: Int): DeadlineDraft {
        val nextLeads = ReminderPreset.toggling(days, reminders.leadDays)
        return copy(
            reminders = ReminderProfile(
                leadDays = nextLeads,
                consequence = reminders.consequence,
                graceDays = reminders.graceDays,
                followUpAfterLapse = reminders.followUpAfterLapse,
                travelMarginDays = reminders.travelMarginDays,
            ),
        )
    }

    fun canSave(selectedBlueprint: ObligationBlueprint?, values: FieldValues, today: CalendarDay): Boolean =
        if (selectedBlueprint != null) {
            dueDay != null || RecurrenceEngine.firstDue(selectedBlueprint, values, today) != null
        } else {
            title.trim().isNotEmpty() && dueDay != null
        }

    /**
     * A draft put back where [available] is what can be added now: a deadline added meanwhile can't be added
     * twice, so what was typed for it stays as one of the person's own.
     */
    fun offeredIn(available: List<ObligationBlueprint>): DeadlineDraft =
        if (available.any { it.key == blueprintKey }) this else copy(blueprintKey = null)

    fun effectiveReminders(selectedBlueprint: ObligationBlueprint?, values: FieldValues): ReminderProfile =
        selectedBlueprint?.remindersFor(values) ?: reminders

    companion object {
        fun initial(available: List<ObligationBlueprint>, values: FieldValues, today: CalendarDay): DeadlineDraft {
            val first = available.firstOrNull() ?: return DeadlineDraft()
            return DeadlineDraft(
                blueprintKey = first.key,
                dueDay = RecurrenceEngine.firstDue(first, values, today),
            )
        }

        fun availableBlueprints(
            snap: com.ar.dosarcusina.store.BinderSnapshot,
            asset: com.ar.dosarcusina.store.schema.Asset,
            template: CategoryTemplate?,
        ): List<ObligationBlueprint> =
            availableBlueprints(
                template,
                snap.pointingAt(com.ar.dosarcusina.store.Tables.obligations, "asset", asset.pk)
                    .mapNotNull { snap.row(com.ar.dosarcusina.store.Tables.obligations, it) },
            )

        fun availableBlueprints(
            template: CategoryTemplate?,
            assetObligations: List<Obligation>,
        ): List<ObligationBlueprint> {
            val existingKeys = assetObligations
                .filter { ObligationStatus.stored(it.statusRaw) != ObligationStatus.ARCHIVED }
                .mapNotNull { it.blueprintKey }
                .toSet()
            return template?.keptBlueprints?.items.orEmpty().filter { it.key !in existingKeys }
        }
    }
}

/** Plain Romanian labels for [DeadlineChoice.Importance]. */
object ImportanceWording {
    fun label(importance: DeadlineChoice.Importance): String = when (importance) {
        DeadlineChoice.Importance.LEGAL -> Word.app("Obligatoriu prin lege").written()
        DeadlineChoice.Importance.MONEY -> Word.app("Ține de bani").written()
        DeadlineChoice.Importance.HEALTH -> Word.app("Ține de sănătate").written()
        DeadlineChoice.Importance.REMINDER -> Word.app("Doar să nu uit").written()
    }
}
