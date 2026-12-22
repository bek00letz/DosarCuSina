package com.ar.dosarcusina.app.paths

import android.app.NotificationManager
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.sideeffects.ReminderActionReceiver
import com.ar.dosarcusina.app.sideeffects.ReminderAlarmReceiver
import com.ar.dosarcusina.app.widgets.WidgetActionReceiver
import com.ar.dosarcusina.core.reminders.ReminderActions
import com.ar.dosarcusina.core.reminders.ReminderIdentifiers
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.obligations.status
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.dueDay
import com.ar.dosarcusina.store.schema.snoozedUntil
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * Every broadcast the app's reminders live on, delivered to its receiver as the phone delivers it:
 * an alarm going off, a reminder's „Am rezolvat” and „Amână 3 zile”, the widget's „Gata”, and the
 * phone's news that its alarms are gone or its clock moved (sent by the system's own shell, since
 * only the system may send those).
 */
@RunWith(AndroidJUnit4::class)
class ReminderReceiversPathTest {
    private lateinit var binder: OpenBinder
    private val made = mutableListOf<Asset>()

    @Before
    fun setUp() {
        OnThePhone.allowNotifications()
        binder = OnThePhone.binder()
    }

    @After
    fun tearDown() {
        for (car in made) {
            binder.refreshSnapshot()
            val current = binder.snapshot.value.all(Tables.assets).firstOrNull { it.id == car.id }
            if (current != null) binder.assets.delete(current)
        }
    }

    @Test
    fun anAlarmGoingOffShowsItsReminder() {
        val deadline = deadline("Revizie anuală")
        val identifier = scheduled(deadline.id).first()
        OnThePhone.app.sendBroadcast(ReminderAlarmReceiver.baseAlarmIntent(OnThePhone.app, identifier))
        OnThePhone.waitFor("the reminder $identifier") { shown().contains(identifier) }
    }

    @Test
    fun aRemindersDoneClosesTheDeadline() {
        val deadline = deadline("Rovinietă")
        val identifier = scheduled(deadline.id).first()
        OnThePhone.app.sendBroadcast(ReminderAlarmReceiver.baseAlarmIntent(OnThePhone.app, identifier))
        OnThePhone.waitFor("the reminder $identifier") { shown().contains(identifier) }

        OnThePhone.app.sendBroadcast(
            ReminderActionReceiver.completeIntent(OnThePhone.app, identifier, deadline.id, due(deadline)),
        )
        OnThePhone.waitFor("„Am rezolvat” to close it") {
            OnThePhone.deadline(binder, deadline.id)?.status == ObligationStatus.DONE
        }
        OnThePhone.waitFor("its reminder to go") { !shown().contains(identifier) }
    }

    @Test
    fun aRemindersSnoozeMovesItThreeDays() {
        val deadline = deadline("Impozit auto")
        val identifier = scheduled(deadline.id).first()
        OnThePhone.app.sendBroadcast(
            ReminderActionReceiver.snoozeIntent(OnThePhone.app, identifier, deadline.id, due(deadline)),
        )
        val until = OnThePhone.today().addingDays(ReminderActions.SNOOZE_DAYS)
        OnThePhone.waitFor("„Amână 3 zile” to snooze it") {
            OnThePhone.deadline(binder, deadline.id)?.snoozedUntil == until
        }
    }

    @Test
    fun theWidgetsDoneClosesTheDeadline() {
        val deadline = deadline("Taxă de pod")
        OnThePhone.app.sendBroadcast(WidgetActionReceiver.completeIntent(OnThePhone.app, deadline.id, due(deadline)))
        OnThePhone.waitFor("the widget's „Gata” to close it") {
            OnThePhone.deadline(binder, deadline.id)?.status == ObligationStatus.DONE
        }
    }

    @Test
    fun thePhonesNewsSetsTheRemindersAgain() {
        val deadline = deadline("Verificare extinctor")
        for (action in SYSTEM_NEWS) {
            val before = scheduled(deadline.id)
            OnThePhone.graph.notificationClient.cancelPending(before)
            assertTrue(action, scheduledNow(deadline.id).isEmpty())
            val answer = OnThePhone.shell("su 0 am broadcast -a $action -n ${OnThePhone.app.packageName}/$RESCHEDULE")
            assertTrue("$action: $answer", answer.contains("Broadcast completed"))
            OnThePhone.waitFor("$action to set the reminders again") { scheduledNow(deadline.id).isNotEmpty() }
        }
    }

    private fun deadline(title: String): Obligation {
        val (car, deadline) = OnThePhone.carWithDeadline(binder, title, inDays = DUE_IN_DAYS)
        made.add(car)
        return deadline
    }

    private fun due(deadline: Obligation) = checkNotNull(deadline.dueDay) { "A deadline has its day" }

    /** The reminders the app has set for [id], once its pass has planned them. */
    private fun scheduled(id: UUID): Set<String> {
        runBlocking { OnThePhone.graph.sideEffects.reconcileNow(binder) }
        OnThePhone.waitFor("the reminders of the new deadline") { scheduledNow(id).isNotEmpty() }
        return scheduledNow(id)
    }

    private fun scheduledNow(id: UUID): Set<String> =
        OnThePhone.graph.notificationClient.pendingIdentifiers()
            .filter { ReminderIdentifiers.obligationId(it) == id }
            .toSortedSet()

    private fun shown(): Set<String> =
        OnThePhone.app.getSystemService(NotificationManager::class.java).activeNotifications
            .mapNotNull { it.tag }
            .toSet()

    private companion object {
        /** Far enough for a reminder a week before, near enough for the widget. */
        const val DUE_IN_DAYS = 10
        const val RESCHEDULE = "com.ar.dosarcusina.app.sideeffects.SystemRescheduleReceiver"
        val SYSTEM_NEWS = listOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
        )
    }
}
