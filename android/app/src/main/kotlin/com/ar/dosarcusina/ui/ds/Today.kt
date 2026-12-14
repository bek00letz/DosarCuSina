package com.ar.dosarcusina.ui.ds

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/**
 * The day screens count from and the time zone they count in, as the iPhone app's screens read
 * the app's calendar afresh: one value for every screen, read again at midnight, when the phone
 * moves to another time zone or its clock is set, and whenever the app comes back to the front.
 * A screen reads it with [LocalToday] and never keeps a day of its own (`remember { today() }`
 * would stay yesterday's after midnight: the DosarTodayOutsideClock detekt rule).
 */
@Immutable
data class Today(val day: CalendarDay, val zone: ZoneId) {
    companion object {
        /** Today where the phone is now. */
        fun now(at: Instant = Instant.now(), zone: ZoneId = DosarCalendar.zone()): Today =
            Today(DosarCalendar.day(at, zone), zone)

        /** How long from [at] until the next day starts in [zone]: when the day must be read again. */
        fun untilNextDay(at: Instant, zone: ZoneId): Duration {
            val next = DosarCalendar.day(at, zone).addingDays(1).startOfDay(zone)
            return Duration.between(at, next)
        }
    }
}

/** Today for the screens; outside [ProvideToday] (the gallery, a test) it is read as it is drawn. */
val LocalToday = compositionLocalOf { Today.now() }

/** Keeps [LocalToday] true for [content]: the one place screens learn that the day changed. */
@Composable
fun ProvideToday(content: @Composable () -> Unit) {
    val context = LocalContext.current
    var today by remember { mutableStateOf(Today.now()) }
    val readAgain = { today = Today.now() }
    // Midnight where the phone is: the next day starts when it says, never after a guessed pause.
    LaunchedEffect(today) {
        delay(Today.untilNextDay(Instant.now(), today.zone).toMillis().coerceAtLeast(0) + MIDNIGHT_MARGIN_MILLIS)
        readAgain()
    }
    // A new time zone, the clock set by hand or by the network, the date changing while asleep.
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = readAgain()
        }
        val changes = IntentFilter().apply {
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, changes, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    // Back in front after a night in the background.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { readAgain() }
    CompositionLocalProvider(LocalToday provides today, content = content)
}

/** A moment past midnight, so the day read then is already the new one, whatever the clock's rounding. */
private const val MIDNIGHT_MARGIN_MILLIS = 1_000L
