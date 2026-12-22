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
import com.ar.dosarcusina.store.locks.isLocked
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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * Where a background action came from, matching iOS `IntentEngine` / `NotificationResponder`. Neither
 * answers in place (iOS's `answersInPlace` is only Siri's and Shortcuts'), and both reach the engine
 * from a broadcast, which can't bring the app forward: whatever a tap leaves for the app, and every tap
 * that couldn't be saved, waits in Urmează under „Nu s-a salvat”.
 */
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
        /** When the person tapped it, for one applied later (a widget's queued „Gata”); null: now. */
        val actedAt: Instant? = null,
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
 * Reminder buttons and widget taps that couldn't be saved, kept on this phone until the cycle they were
 * for closes, anywhere (its own page, Urmează, another device, an import), or the person dismisses them,
 * as the iPhone app's `OutsideActionFailures` (ios/DosarCuSina/Intents/IntentEngine.swift). Urmează
 * shows them under „Nu s-a salvat”. One per deadline, the latest.
 */
class OutsideActionFailures(
    private val file: File,
    private val log: PersistenceLog,
) {
    /** One action that couldn't be saved. */
    data class Failure(
        val obligationId: UUID,
        /**
         * The cycle the action was for. Null only for one kept before the cycle was (a bare id): it is
         * given the deadline's open cycle the first time it is settled ([settled]).
         */
        val cycle: CalendarDay?,
        /** What was tapped; null for one kept before it was. */
        val change: DeadlineChange?,
        val surface: OutsideSurface?,
        val failedAt: Instant?,
    ) {
        /** Whether it is still about the deadline as it is: active, and on the cycle it was for. */
        fun isFor(status: ObligationStatus, dueDay: CalendarDay): Boolean =
            status == ObligationStatus.ACTIVE && (cycle == null || cycle == dueDay)
    }

    private val lock = Any()
    private val state = MutableStateFlow(readInitial())

    /** Every failure kept, newest first. */
    val failures: StateFlow<List<Failure>> = state.asStateFlow()

    /** Keeps [action]'s failure, in place of any earlier one for its deadline. */
    fun record(action: OutsideAction, surface: OutsideSurface, at: Instant) {
        val failure = Failure(action.obligationId, action.cycle, action.change, surface, at)
        update { items -> listOf(failure) + items.filterNot { it.obligationId == action.obligationId } }
    }

    /** The person dismissed it („Ascunde”). A retry that saves doesn't: its cycle closing does ([settle]). */
    fun dismiss(obligationId: UUID) {
        update { items -> items.filterNot { it.obligationId == obligationId } }
    }

    /** Forgets every failure whose cycle has closed: [openCycles] holds each active deadline's due day. */
    fun settle(openCycles: Map<UUID, CalendarDay>) {
        update { items -> settled(items, openCycles) }
    }

    private fun update(transform: (List<Failure>) -> List<Failure>) {
        synchronized(lock) {
            val current = state.value
            val next = transform(current)
            if (next != current) {
                state.value = next
                JsonFileStore.writeJson(file, buildJsonArray { next.forEach { add(json(it)) } }, log, WRITING)
            }
        }
    }

    private fun readInitial(): List<Failure> {
        val array = JsonFileStore.readJson(file, log, "Reading outside action failures") as? JsonArray
            ?: return emptyList()
        return array.mapNotNull(::failure).distinctBy { it.obligationId }
    }

    companion object {
        private const val WRITING = "Writing outside action failures"

        /**
         * The failures still worth showing: their deadline active and on the cycle they were for. One kept
         * before failures carried their cycle takes the deadline's open one, which is what it was kept for.
         */
        fun settled(items: List<Failure>, openCycles: Map<UUID, CalendarDay>): List<Failure> =
            items.mapNotNull { failure ->
                val open = openCycles[failure.obligationId] ?: return@mapNotNull null
                when (failure.cycle) {
                    null -> failure.copy(cycle = open)
                    open -> failure
                    else -> null
                }
            }

        private fun json(failure: Failure): JsonObject = buildJsonObject {
            put("obligationId", JsonPrimitive(failure.obligationId.toString().lowercase()))
            failure.cycle?.let { put("cycle", JsonPrimitive(StoredDay.text(it))) }
            failure.change?.let { put("action", JsonPrimitive(it.name.lowercase())) }
            failure.surface?.let { put("surface", JsonPrimitive(it.name.lowercase())) }
            failure.failedAt?.let { put("failedAt", JsonPrimitive(it.toString())) }
        }

        /** A failure as kept: an object, or a bare id from before failures carried their cycle. */
        private fun failure(element: JsonElement): Failure? {
            if (element is JsonPrimitive) {
                val id = element.takeIf { it.isString }?.content?.let(::parseUuid) ?: return null
                return Failure(id, cycle = null, change = null, surface = null, failedAt = null)
            }
            val obj = element as? JsonObject ?: return null
            val id = obj.text("obligationId")?.let(::parseUuid) ?: return null
            return Failure(
                obligationId = id,
                cycle = StoredDay.day(obj.text("cycle")),
                change = DeadlineChange.entries.firstOrNull { it.name.lowercase() == obj.text("action") },
                surface = OutsideSurface.entries.firstOrNull { it.name.lowercase() == obj.text("surface") },
                failedAt = obj.text("failedAt")?.let { runCatching { Instant.parse(it) }.getOrNull() },
            )
        }

        private fun JsonObject.text(key: String): String? =
            (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
}

/**
 * Persistent queue of widget „Gata” taps waiting for the binder to open (or if an action ran while
 * the store was busy), drained into [OutsideActionEngine] by [SideEffectsCoordinator]. One per file in
 * the process ([at]): the widget's tap, the widget's drawing and the coordinator share it, so a tap is
 * never written over by another's read and write.
 */
class WidgetCompletionQueue private constructor(
    private val file: File,
    private val log: PersistenceLog,
) {
    private val lock = Any()

    fun all(): List<WidgetCompletion> = synchronized(lock) { readAll() }

    /** Adds a tap; the same cycle twice is kept once. */
    fun enqueue(completion: WidgetCompletion) {
        synchronized(lock) {
            val current = readAll()
            val known = current.any { it.obligationId == completion.obligationId && it.dueDay == completion.dueDay }
            if (!known) writeAll(current + completion)
        }
    }

    /** Takes out the taps [handled], and any older than [MAX_AGE] at [now], as iOS's queue. */
    fun remove(handled: Collection<WidgetCompletion>, now: Instant) {
        synchronized(lock) {
            val current = readAll()
            val oldest = now.minus(MAX_AGE)
            val next = current.filterNot { it in handled || it.requestedAt?.isBefore(oldest) == true }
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

    companion object {
        /** The queue's file in the widgets folder. */
        const val FILE_NAME: String = "completion-queue.json"

        /** A tap older than this is dropped unapplied, as iOS's `WidgetCompletionQueue.maxAge`: they moved on. */
        val MAX_AGE: Duration = Duration.ofDays(30)

        private val instances = HashMap<String, WidgetCompletionQueue>()

        /** The one queue for [file] in this process. */
        fun at(file: File, log: PersistenceLog): WidgetCompletionQueue = synchronized(instances) {
            instances.getOrPut(file.absoluteFile.normalize().path) { WidgetCompletionQueue(file, log) }
        }

        /** The one queue in [widgetsDir]. */
        fun inFolder(widgetsDir: File, log: PersistenceLog): WidgetCompletionQueue =
            at(File(widgetsDir, FILE_NAME), log)
    }

    private fun readAll(): List<WidgetCompletion> {
        val array = JsonFileStore.readJson(file, log, "Reading widget completion queue") as? JsonArray
            ?: return emptyList()
        return array.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val id = obj["obligationId"]?.jsonPrimitive?.content?.let(::parseUuid) ?: return@mapNotNull null
            val day = StoredDay.day(obj["dueDay"]?.jsonPrimitive?.content) ?: return@mapNotNull null
            val requestedAt = (obj["requestedAt"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?.let { runCatching { Instant.parse(it) }.getOrNull() }
            WidgetCompletion(id, day, requestedAt)
        }
    }

    private fun writeAll(items: List<WidgetCompletion>) {
        val array = buildJsonArray {
            for (item in items) {
                add(
                    buildJsonObject {
                        put("obligationId", JsonPrimitive(item.obligationId.toString().lowercase()))
                        put("dueDay", JsonPrimitive(StoredDay.text(item.dueDay)))
                        item.requestedAt?.let { put("requestedAt", JsonPrimitive(it.toString())) }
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
    /**
     * [perform] against the binder, or, when it couldn't be opened, the tap kept for Urmează, as iOS's
     * `IntentEngine.perform` does when the store is unavailable. Either way the tap is saved or kept.
     */
    fun performOrKeep(
        binder: OpenBinder?,
        action: OutsideAction,
        surface: OutsideSurface,
        now: Instant = Instant.now(),
        zone: ZoneId = DosarCalendar.zone(),
    ): OutsideOutcome {
        if (binder != null) return perform(binder, action, surface, now, zone)
        failures.record(action, surface, now)
        return OutsideOutcome.Failed(action.obligationId)
    }

    fun perform(
        binder: OpenBinder,
        action: OutsideAction,
        surface: OutsideSurface,
        now: Instant = Instant.now(),
        zone: ZoneId = DosarCalendar.zone(),
    ): OutsideOutcome {
        val snap = binder.snapshot.value
        val obligation = snap.all(Tables.obligations).firstOrNull { it.id == action.obligationId }
        if (obligation == null || obligation.status == ObligationStatus.ARCHIVED) return OutsideOutcome.AlreadyClosed
        val outcome = decide(binder, snap, obligation, action, surface, now, zone)
        // What only the app can do (unlock first, ask a new day or a document), from a surface that can't
        // open it: the deadline waits in Urmează, as on the iPhone (`.leftForTheApp`, `.needsTheApp`).
        // An example's never does: iOS skips examples before anything else.
        if (outcome is OutsideOutcome.OpenApp && !obligation.isExample) {
            failures.record(action, surface, actedAt(action, now))
        }
        return outcome
    }

    @Suppress("LongParameterList")
    private fun decide(
        binder: OpenBinder,
        snap: com.ar.dosarcusina.store.BinderSnapshot,
        obligation: com.ar.dosarcusina.store.schema.Obligation,
        action: OutsideAction,
        surface: OutsideSurface,
        now: Instant,
        zone: ZoneId,
    ): OutsideOutcome {
        val appLockOn = (preferences[PREF_APP_LOCK] as? JsonPrimitive)?.booleanOrNull == true
        val locks = binder.binderLocks(snap)
        val asset = obligation.asset?.let { pk -> snap.all(Tables.assets).firstOrNull { it.pk == pk } }
        val isSensitive = locks.isLocked(obligation, asset)
        // The lock's one rule: closing a locked one opens the app to unlock first; „Amână” goes through
        // where it is, even from the lock screen.
        if (action.change.asksToUnlock(inLockedCategory = OutsideAppLock.protects(appLockOn) || isSensitive)) {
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
            ).complete(obligation = obligation, on = action.actedAt?.let { minOf(it, now) }, cycle = action.cycle)
            OutsideOutcome.Applied
        } catch (_: ObligationActionError.CycleClosed) {
            OutsideOutcome.AlreadyClosed
        } catch (_: ObligationActionError.NotActive) {
            OutsideOutcome.AlreadyClosed
        } catch (
            // Any unexpected storage error marks the row for retry inside Urmează.
            @Suppress("TooGenericExceptionCaught") error: Exception,
        ) {
            log.failed("Outside complete (${surface.name})", error)
            failures.record(action, surface, actedAt(action, now))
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
            return OutsideOutcome.AlreadyClosed
        }
        return try {
            actions.snooze(obligation = obligation, days = action.days)
            OutsideOutcome.Applied
        } catch (_: ObligationActionError.NotActive) {
            OutsideOutcome.AlreadyClosed
        } catch (
            @Suppress("TooGenericExceptionCaught") error: Exception,
        ) {
            log.failed("Outside snooze (${surface.name})", error)
            failures.record(action, surface, now)
            OutsideOutcome.Failed(action.obligationId)
        }
    }
}

/** When the person acted: a queued tap's own moment (never later than [now]: a clock set back can't date it ahead). */
private fun actedAt(action: OutsideAction, now: Instant): Instant =
    (action as? OutsideAction.Complete)?.actedAt?.let { minOf(it, now) } ?: now

private fun parseUuid(raw: String): UUID? = try {
    UUID.fromString(raw)
} catch (_: IllegalArgumentException) {
    null
}
