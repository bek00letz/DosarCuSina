package com.ar.dosarcusina.ui.locks

import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.phone.PhonePreferences
import com.ar.dosarcusina.ui.shell.PREF_APP_LOCK
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.Executor

/** The whole-app lock, set the one way from Setări and the first run: asked, then on disk before it counts. */
class AppLockChoiceTest {
    @TempDir
    lateinit var root: File

    private val lines = ArrayList<String>()
    private val direct = Executor { it.run() }
    private val confirms = UnlockSession(LockPrompt.Direct, monotonicClock = { 0L })

    private fun preferences(file: File = File(root, "preferences.json")) =
        PhonePreferences(file, direct, PhoneLog(lines::add), AppLockChoice.WHEN_UNREADABLE)

    @Test
    fun `only a lock set off reads as off, and any other value kept reads as on`() {
        fun isOn(value: JsonElement?) =
            AppLockChoice.isOn(if (value == null) emptyMap() else mapOf(PREF_APP_LOCK to value))
        assertFalse(isOn(null), "Nothing kept: never turned on")
        assertFalse(isOn(JsonPrimitive(false)))
        assertTrue(isOn(JsonPrimitive(true)))
        assertTrue(isOn(JsonPrimitive("false")), "Text, not the choice")
        assertTrue(isOn(JsonPrimitive(0)))
        assertTrue(isOn(JsonNull))
        assertTrue(isOn(JsonObject(emptyMap())), "A value a newer build wrote")
    }

    @Test
    fun `turned on, it is kept on disk and reads as on`() = runBlocking {
        val preferences = preferences()
        val choice = AppLockChoice(preferences, confirms)
        assertEquals(AppLockChoice.Outcome.Kept, choice.set(true, "Confirmă că ești tu."))
        assertTrue(choice.isOn)
        assertTrue(AppLockChoice(preferences(), confirms).isOn, "Still on when the app starts again")
    }

    @Test
    fun `a choice that can't be written leaves the lock, and the first run's switch, where it was`() = runBlocking {
        root.resolve("blocked").writeText("a file, not a folder")
        val choice = AppLockChoice(preferences(File(root, "blocked/preferences.json")), confirms)
        val outcome = choice.set(true, "Confirmă că ești tu.")
        assertInstanceOf(AppLockChoice.Outcome.NotKept::class.java, outcome)
        assertTrue((outcome as AppLockChoice.Outcome.NotKept).message.isNotBlank())
        assertFalse(choice.isOn, "The switch shows the lock as kept: still off")
    }

    @Test
    fun `nothing changes when the person doesn't confirm`() = runBlocking {
        val refused = UnlockSession(LockPrompt { UnlockResult.CANCELLED }, monotonicClock = { 0L })
        val choice = AppLockChoice(preferences(), refused)
        val outcome = choice.set(true, "Confirmă că ești tu.")
        assertEquals(AppLockChoice.Outcome.NotConfirmed(UnlockResult.CANCELLED), outcome)
        assertFalse(choice.isOn)
    }

    @Test
    fun `a preferences file that can't be read starts the first run with the lock on`() {
        val file = File(root, "preferences.json").apply { writeText("""{"security.appLock":fal""") }
        assertTrue(AppLockChoice(preferences(file), confirms).isOn)
        assertFalse(AppLockChoice(preferences(File(root, "none.json")), confirms).isOn, "A first run starts off")
    }
}
