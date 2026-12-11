@file:Suppress("MatchingDeclarationName") // OutsideSurface, OutsideAction, Failures, Queue, and Engine live together.

package com.ar.dosarcusina.app.sideeffects

import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.phone.JsonFileStore
import com.ar.dosarcusina.app.phone.PhonePreferences
import com.ar.dosarcusina.core.deadlines.DeadlineChange
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.core.values.StoredDay
import com.ar.dosarcusina.core.widgets.WidgetCompletion
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.obligations.ObligationActionError
import com.ar.dosarcusina.store.obligations.completion
import com.ar.dosarcusina.store.obligations.status
import com.ar.dosarcusina.store.schema.keptBlueprints
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.PREF_APP_LOCK
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** Where a background action came from, matching iOS `IntentEngine` / `NotificationResponder`. */
enum class OutsideSurface {
    NOTIFICATION,
    WIDGET,
}

sealed interface OutsideAction {
    val obligationId: UUID

    /** The cycle the person saw: the action applies only while the deadline is still on it. */
    val cycle: CalendarDay?

    /** What it does to the deadline, for the lock's one rule ([DeadlineChange]). */
    val change: DeadlineChange

    data class Complete(
        override val obligationId: UUID,
        override val cycle: CalendarDay,
    ) : OutsideAction {
        override val change: DeadlineChange get() = DeadlineChange.CLOSE
    }

    /**
     * „Amână”: the deadline comes back [days] days later; a reminder's button gives
     * `ReminderActions.SNOOZE_DAYS`. Only while [cycle] is still open; a reminder posted before it
     * carried its cycle (null) snoozes the open one, as it did then.
     */
    data class Snooze(
        override val obligationId: UUID,
        override val cycle: CalendarDay?,
        val days: Int,
    ) : OutsideAction {
        override val change: DeadlineChange get() = DeadlineChange.SNOOZE
    }
}

sealed interface OutsideOutcome {
    data object Applied : OutsideOutcome
    data object AlreadyClosed : OutsideOutcome
    data class OpenApp(val route: AppRoute) : OutsideOutcome
    data class Failed(val obligationId: UUID) : OutsideOutcome
}

/**
 * Persistent list of obligations whose last widget or notification action could not save cleanly,
 * so `Urmează` surfaces them at the top under „Nu s-a salvat” until the user retries or closes.
 */
class OutsideActionFailures(
    private val file: File,
    private val log: PersistenceLog,
) {
    private val lock = Any()
    private val state = MutableStateFlow<Set<UUID>>(readInitial())

    val failedIds: StateFlow<Set<UUID>> = state.asStateFlow()

    fun record(obligationId: UUID) {
        update { it + obligationId }
    }

    fun clear(obligationId: UUID) {
        update { it - obligationId }
    }

    fun retainOnly(openIds: Set<UUID>) {
        update { it.intersect(openIds) }
    }

    private fun update(transform: (Set<UUID>) -> Set<UUID>) {
        synchronized(lock) {
            val current = state.value
            val next = transform(current)
            if (next != current) {
                state.value = next
                val array = buildJsonArray {
                    next.sortedBy { it.toString() }.forEach { add(JsonPrimitive(it.toString())) }
                }
                JsonFileStore.writeJson(file, array, log, "Writing outside action failures")
            }
        }
    }

    private fun readInitial(): Set<UUID> {
        val array = JsonFileStore.readJson(file, log, "Reading outside action failures") as? JsonArray
            ?: return emptySet()
        return array.mapNotNull { element ->
            (element as? JsonPrimitive)?.takeIf { it.isString }?.content?.let(::parseUuid)
        }.toSet()
    }
}

/**
 * Persistent queue of widget „Gata” taps waiting for the binder to open (or if an action ran while
 * the store was busy), drained into [OutsideActionEngine] by [SideEffectsCoordinator].
 */
class WidgetCompletionQueue(
    private val file: File,
    private val log: PersistenceLog,
) {
    private val lock = Any()

    fun all(): List<WidgetCompletion> = synchronized(lock) { readAll() }

    fun enqueue(completion: WidgetCompletion) {
        synchronized(lock) {
            val current = readAll()
            if (completion !in current) writeAll(current + completion)
        }
    }

    fun remove(completion: WidgetCompletion) {
        synchronized(lock) {
            val current = readAll()
            val next = current.filterNot { it == completion }
            if (next.size != current.size) writeAll(next)
        }
    }

    fun retainOnly(openIds: Set<UUID>) {
        synchronized(lock) {
            val current = readAll()
            val next = current.filter { it.obligationId in openIds }
            if (next.size != current.size) writeAll(next)
        }
    }

    private fun readAll(): List<WidgetCompletion> {
        val array = JsonFileStore.readJson(file, log, "Reading widget completion queue") as? JsonArray
            ?: return emptyList()
        return array.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val id = obj["obligationId"]?.jsonPrimitive?.content?.let(::parseUuid) ?: return@mapNotNull null
            val day = StoredDay.day(obj["dueDay"]?.jsonPrimitive?.content) ?: return@mapNotNull null
            WidgetCompletion(id, day)
        }
    }

    private fun writeAll(items: List<WidgetCompletion>) {
        val array = buildJsonArray {
            for (item in items) {
                add(
                    buildJsonObject {
                        put("obligationId", JsonPrimitive(item.obligationId.toString().lowercase()))
                        put("dueDay", JsonPrimitive(StoredDay.text(item.dueDay)))
                    },
                )
            }
        }
        JsonFileStore.writeJson(file, array, log, "Writing widget completion queue")
    }
}

/**
 * The single engine handling reminder and widget quick actions against [OpenBinder]:
 * enforces app & category locks, in-app completion questions, and idempotent cycle checks.
 */
class OutsideActionEngine(
    private val preferences: PhonePreferences,
    private val failures: OutsideActionFailures,
    private val log: PersistenceLog,
) {
    fun perform(
        binder: OpenBinder,
        action: OutsideAction,
        surface: OutsideSurface,
        now: Instant = Instant.now(),
        zone: ZoneId = DosarCalendar.zone(),
    ): OutsideOutcome {
        val snap = binder.snapshot.value
        val obligation = snap.all(Tables.obligations).firstOrNull { it.id == action.obligationId }
        if (obligation == null || obligation.status == ObligationStatus.ARCHIVED) {
            failures.clear(action.obligationId)
            return OutsideOutcome.AlreadyClosed
        }
        val appLockOn = (preferences[PREF_APP_LOCK] as? JsonPrimitive)?.booleanOrNull == true
        val locks = binder.binderLocks(snap)
        val asset = obligation.asset?.let { pk -> snap.all(Tables.assets).firstOrNull { it.pk == pk } }
        val isSensitive = asset?.let { locks.isLocked(it.templateKey) } ?: false
        // The lock's one rule: closing a locked one opens the app to unlock first; „Amână” goes through
        // where it is, even from the lock screen.
        if (action.change.asksToUnlock(inLockedCategory = appLockOn || isSensitive)) {
            val route = when (action) {
                is OutsideAction.Complete -> AppRoute.Completion(action.obligationId, action.cycle)
                is OutsideAction.Snooze -> AppRoute.Obligation(action.obligationId)
            }
            return OutsideOutcome.OpenApp(route)
        }
        return when (action) {
            is OutsideAction.Complete -> performComplete(binder, snap, asset, obligation, action, now, zone, surface)
            is OutsideAction.Snooze -> performSnooze(binder, obligation, action, now, zone, surface)
        }
    }

    private fun performComplete(
        binder: OpenBinder,
        snap: com.ar.dosarcusina.store.BinderSnapshot,
        asset: com.ar.dosarcusina.store.schema.Asset?,
        obligation: com.ar.dosarcusina.store.schema.Obligation,
        action: OutsideAction.Complete,
        now: Instant,
        zone: ZoneId,
        surface: OutsideSurface,
    ): OutsideOutcome {
        val template = asset?.let { a -> snap.all(Tables.templates).byKey()[a.templateKey] }
        val shape = obligation.completion(template?.keptBlueprints?.items.orEmpty())
        if (obligation.isExample || !shape.closesOutsideTheApp) {
            return OutsideOutcome.OpenApp(AppRoute.Completion(action.obligationId, action.cycle))
        }
        return try {
            com.ar.dosarcusina.store.obligations.ObligationActions(
                unit = binder.unit,
                now = { now },
                zone = { zone },
            ).complete(obligation = obligation, cycle = action.cycle)
            failures.clear(action.obligationId)
            OutsideOutcome.Applied
        } catch (_: ObligationActionError.CycleClosed) {
            failures.clear(action.obligationId)
            OutsideOutcome.AlreadyClosed
        } catch (_: ObligationActionError.NotActive) {
            failures.clear(action.obligationId)
            OutsideOutcome.AlreadyClosed
        } catch (
            // Any unexpected storage error marks the row for retry inside Urmează.
            @Suppress("TooGenericExceptionCaught") error: Exception,
        ) {
            log.failed("Outside complete (${surface.name})", error)
            failures.record(action.obligationId)
            OutsideOutcome.Failed(action.obligationId)
        }
    }

    private fun performSnooze(
        binder: OpenBinder,
        obligation: com.ar.dosarcusina.store.schema.Obligation,
        action: OutsideAction.Snooze,
        now: Instant,
        zone: ZoneId,
        surface: OutsideSurface,
    ): OutsideOutcome {
        if (obligation.isExample) return OutsideOutcome.OpenApp(AppRoute.Obligation(action.obligationId))
        val actions = com.ar.dosarcusina.store.obligations.ObligationActions(
            unit = binder.unit,
            now = { now },
            zone = { zone },
        )
        // Only for the cycle the reminder was about: an old reminder never snoozes the next one.
        if (action.cycle?.let { actions.isOpen(obligation, it) } == false) {
            failures.clear(action.obligationId)
            return OutsideOutcome.AlreadyClosed
        }
        return try {
            actions.snooze(obligation = obligation, days = action.days)
            failures.clear(action.obligationId)
            OutsideOutcome.Applied
        } catch (_: ObligationActionError.NotActive) {
            failures.clear(action.obligationId)
            OutsideOutcome.AlreadyClosed
        } catch (
            @Suppress("TooGenericExceptionCaught") error: Exception,
        ) {
            log.failed("Outside snooze (${surface.name})", error)
            failures.record(action.obligationId)
            OutsideOutcome.Failed(action.obligationId)
        }
    }
}

private fun parseUuid(raw: String): UUID? = try {
    UUID.fromString(raw)
} catch (_: IllegalArgumentException) {
    null
}
