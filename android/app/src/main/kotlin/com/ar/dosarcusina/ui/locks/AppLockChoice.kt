package com.ar.dosarcusina.ui.locks

import com.ar.dosarcusina.app.phone.PhonePreferences
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.ui.shell.PREF_APP_LOCK
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * The whole-app lock, set the one way from Setări and from the first run alike: turning it on asks
 * for the phone's lock, turning it off asks as every lowering does ([UnlockSession.confirmLowering]),
 * and the choice is on disk before it counts ([PhonePreferences.keep], off the main thread). A choice
 * that can't be kept leaves the lock as it was and says that saving didn't work.
 */
class AppLockChoice(private val preferences: PhonePreferences, private val session: UnlockSession) {
    /** How a change ended. */
    sealed interface Outcome {
        /** Kept: the lock is now as asked. */
        data object Kept : Outcome

        /** The person didn't confirm; [result] says how, when the phone asked. Nothing changed. */
        data class NotConfirmed(val result: UnlockResult?) : Outcome

        /** It couldn't be kept; [message] says so. Nothing changed. */
        data class NotKept(val message: String) : Outcome
    }

    /** Whether the lock is on, as kept now. */
    val isOn: Boolean get() = isOn(preferences.values.value)

    /** Turns the lock [on] or off, asking first with [reason]. */
    suspend fun set(on: Boolean, reason: String): Outcome {
        if (on) {
            val result = session.unlock(reason)
            if (result != UnlockResult.SUCCESS) return Outcome.NotConfirmed(result)
        } else {
            session.confirmLowering(reason) ?: return Outcome.NotConfirmed(null)
        }
        return try {
            withContext(Dispatchers.IO) { preferences.keep(PREF_APP_LOCK, JsonPrimitive(on)) }
            Outcome.Kept
        } catch (@Suppress("TooGenericExceptionCaught") error: Exception) {
            Outcome.NotKept(SaveFailureWording.message(error, formKept = false))
        }
    }

    companion object {
        /** What a preferences file that is there and can't be read stands for: the lock on. */
        val WHEN_UNREADABLE: Map<String, JsonPrimitive> = mapOf(PREF_APP_LOCK to JsonPrimitive(true))

        /**
         * Whether [values], this phone's preferences, keep the whole-app lock on: the one reading for
         * every surface. Off only when it was set off; nothing kept means never turned on, and any
         * other value (one a newer build wrote, one damaged) means on (locks fail closed).
         */
        fun isOn(values: Map<String, JsonElement>): Boolean {
            val kept = values[PREF_APP_LOCK] ?: return false
            return !(kept is JsonPrimitive && !kept.isString && kept.booleanOrNull == false)
        }
    }
}
