package com.ar.dosarcusina.app.sideeffects

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.ar.dosarcusina.app.DosarApplication
import com.ar.dosarcusina.core.values.CalendarDay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/**
 * The phone's time moving under the app, as iOS's `SideEffectsCoordinator.timeChanges`: midnight
 * passing, the time zone changing, the clock being set. Each runs the usual pass, so the badge, the
 * widget's „Azi” and the reminders count days where the phone is now.
 *
 * - Midnight: Android tells an app the date changed only while it runs (`ACTION_DATE_CHANGED` reaches
 *   no receiver in the manifest from Android 8 on), so every pass sets an alarm for the next midnight
 *   ([MidnightAlarm]), which runs a pass whether or not the app is open; while it runs, the date
 *   changing runs one too ([listenWhileRunning]).
 * - The time zone and the clock: the manifest's `SystemRescheduleReceiver` hears both on every Android
 *   version, the app running or not, and so does [listenWhileRunning] while it runs.
 */
object TimeChanges {
    /** The moment the next day starts in [zone], after [now]. */
    fun nextMidnight(now: Instant, zone: ZoneId): Instant = CalendarDay.of(now, zone).addingDays(1).moment(0, zone)

    /** Runs a pass whenever the date, the time or the time zone changes while the app runs. */
    fun listenWhileRunning(app: DosarApplication) {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(
            app,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = runPass(app, goAsync())
            },
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    /** One pass for the binder as it is now, away from the main thread. */
    internal fun runPass(app: DosarApplication, pending: BroadcastReceiver.PendingResult) {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                app.graph.ready()?.let { app.graph.sideEffects.reconcileNow(it) }
            } finally {
                pending.finish()
            }
        }
    }
}

/** Where the coordinator sets the next midnight's pass ([TimeChanges]); none in tests. */
fun interface MidnightAlarm {
    fun setFor(moment: Instant)

    companion object {
        val NONE: MidnightAlarm = MidnightAlarm {}
    }
}

/**
 * The next midnight's pass, one alarm set again by every pass. Not exact (no `SCHEDULE_EXACT_ALARM`) and
 * not waking the phone: it runs as the phone next wakes after midnight, which is when anything shows.
 */
class AndroidMidnightAlarm(private val context: Context) : MidnightAlarm {
    override fun setFor(moment: Instant) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val pending = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, NewDayReceiver::class.java).setAction(NewDayReceiver.ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        alarms.setAndAllowWhileIdle(AlarmManager.RTC, moment.toEpochMilli(), pending)
    }
}

/** The next midnight's alarm ([AndroidMidnightAlarm]): a pass for the new day. The app's own only. */
class NewDayReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val app = context.applicationContext as? DosarApplication ?: return
        TimeChanges.runPass(app, goAsync())
    }

    companion object {
        const val ACTION: String = "com.ar.dosarcusina.action.NEW_DAY"
    }
}
