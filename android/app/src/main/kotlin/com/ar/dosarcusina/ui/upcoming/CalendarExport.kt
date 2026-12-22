package com.ar.dosarcusina.ui.upcoming

import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.store.obligations.dueDay
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.ui.ds.DSToastCenter
import com.ar.dosarcusina.ui.ds.OtherAppTask
import com.ar.dosarcusina.ui.ds.OtherApps
import java.time.ZoneId

/**
 * The all-day event values [CalendarExport] puts into Android's calendar insert sheet.
 * Kept as a plain value type so JVM unit tests verify exact day boundaries and [DosarCalendar.zone]
 * mapping without touching Android framework stubs.
 */
data class CalendarEventSpec(
    val title: String,
    val description: String,
    val beginMillis: Long,
    val endMillis: Long,
    val allDay: Boolean = true,
)

/**
 * Exports a deadline as an all-day event into the phone's calendar app.
 */
object CalendarExport {
    private const val TITLE_SEPARATOR = " — "
    private const val NOTE_SEPARATOR = "\n"

    /** Builds the all-day event spec for [obligation] in [zone]. */
    fun spec(
        obligation: Obligation,
        assetName: String? = null,
        note: String? = null,
        zone: ZoneId = DosarCalendar.zone(),
    ): CalendarEventSpec = spec(
        title = obligation.title,
        dueDay = obligation.dueDay(zone),
        assetName = assetName,
        note = note ?: obligation.notes,
        zone = zone,
    )

    /** Builds the all-day event spec for [dueDay] in [zone]. */
    fun spec(
        title: String,
        dueDay: CalendarDay,
        assetName: String? = null,
        note: String? = null,
        zone: ZoneId = DosarCalendar.zone(),
    ): CalendarEventSpec {
        val cleanAsset = assetName?.trim().orEmpty().ifEmpty { null }
        val cleanNote = note?.trim().orEmpty().ifEmpty { null }
        val eventTitle = if (cleanAsset != null) "$title$TITLE_SEPARATOR$cleanAsset" else title
        val description = listOfNotNull(cleanAsset, cleanNote).joinToString(NOTE_SEPARATOR)
        val startMillis = dueDay.startOfDay(zone).toEpochMilli()
        val endMillis = dueDay.addingDays(1).startOfDay(zone).toEpochMilli()
        return CalendarEventSpec(
            title = eventTitle,
            description = description,
            beginMillis = startMillis,
            endMillis = endMillis,
            allDay = true,
        )
    }

    /** Creates an [Intent.ACTION_INSERT] for [CalendarContract.Events.CONTENT_URI] with [spec] extras. */
    fun insertIntent(spec: CalendarEventSpec): Intent =
        Intent(Intent.ACTION_INSERT)
            .setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, spec.title)
            .putExtra(CalendarContract.Events.DESCRIPTION, spec.description)
            .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, spec.allDay)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, spec.beginMillis)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, spec.endMillis)

    /** Creates an [Intent.ACTION_INSERT] for [obligation] in [zone]. */
    fun insertIntent(
        obligation: Obligation,
        assetName: String? = null,
        note: String? = null,
        zone: ZoneId = DosarCalendar.zone(),
    ): Intent = insertIntent(spec(obligation, assetName, note, zone))

    /**
     * Opens the phone's calendar to add [obligation], through [OtherApps]: a device with no calendar
     * app says so in the failure toast. Whether it opened.
     */
    fun launch(
        context: Context,
        toasts: DSToastCenter?,
        obligation: Obligation,
        assetName: String? = null,
        note: String? = null,
        zone: ZoneId = DosarCalendar.zone(),
    ): Boolean = OtherApps.open(context, toasts, OtherAppTask.CALENDAR, insertIntent(obligation, assetName, note, zone))
}
