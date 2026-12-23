package com.ar.dosarcusina.app.forms

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.paths.OnThePhone
import com.ar.dosarcusina.app.paths.PlaceholderPdf
import com.ar.dosarcusina.core.readings.ReadingSource
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.PREF_ONBOARDING_DONE
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.util.UUID

/**
 * A form comes back as it was left when Android makes the screen again (bold text turned on, the
 * phone's language changed): what was typed, the paper picked, a save tapped just before, and the
 * question a save asked. Each form is opened the way a person opens it. What was typed is kept in
 * memory only, never in what Android saves of the screen. They run against the debug build and the
 * release build shrunk as Google Play gets it.
 */
@RunWith(AndroidJUnit4::class)
class FormsComeBackTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var binder: OpenBinder
    private lateinit var records: FormRecords
    private val screen by lazy { FormOnScreen(compose) }

    @Before
    fun openTheBinder() {
        binder = OnThePhone.binder()
        records = FormRecords(binder)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            OnThePhone.graph.preferences[PREF_ONBOARDING_DONE] = JsonPrimitive(true)
        }
    }

    @Test
    fun aVisitComesBackWithItsWordsAndItsPaperAndNothingTypedIsInTheSavedState() {
        val car = records.car()
        val name = "factura-${UUID.randomUUID()}.pdf"
        val invoice = OnThePhone.download(name, "application/pdf", PlaceholderPdf.invoice())
        val saved = SavedStates()
        Intents.init()
        try {
            Intents.intending(hasAction(Intent.ACTION_OPEN_DOCUMENT))
                .respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(invoice)))
            records.open(AppRoute.AddVisit(car.id)).use { scenario ->
                screen.tap("Atașează factura")
                screen.tap("Din Fișiere")
                screen.waitFor("the invoice to be read") { screen.exists(hasText(REMOVE_PAPER)) }
                screen.writeWork(NOTE)
                saved.watching(scenario) { scenario.recreate() }

                screen.waitFor("the form made again") { screen.exists(hasSetTextAction() and hasText(NOTE)) }
                assertTrue("the invoice is still there", screen.exists(hasText(REMOVE_PAPER)))
                assertFalse("what was typed isn't in the saved state", saved.holds(NOTE))
            }
        } finally {
            Intents.release()
        }
    }

    @Test
    fun aVisitWrittenThroughScriuEuComesBack() {
        val car = records.car()
        records.open(AppRoute.Intake).use { scenario ->
            screen.tap("Vizită")
            screen.tap(car.name)
            screen.writeWork(NOTE)
            scenario.recreate()
            screen.waitFor("the visit form made again") { screen.exists(hasSetTextAction() and hasText(NOTE)) }
        }
    }

    @Test
    fun aVisitSavedAsTheScreenIsMadeAgainIsFiledOnceAndTheFormCloses() {
        val car = records.car()
        records.open(AppRoute.AddVisit(car.id)).use { scenario ->
            screen.type("Total", "350")
            screen.writeWork(NOTE)
            screen.tap(SAVE_VISIT)
            scenario.recreate()
            screen.waitFor("the visit filed") { records.visits(car) == 1 }
            screen.waitFor("the form to close") { !screen.exists(hasText(SAVE_VISIT)) }
            assertEquals(1, records.visits(car))

            // Its close was told: the next sheet the shell is asked for comes up.
            scenario.onActivity { it.shell.router(binder).open(AppRoute.AddVisit(car.id)) }
            screen.waitFor("the next sheet") { screen.exists(hasText(SAVE_VISIT)) }
        }
    }

    @Test
    fun theQuestionASaveAskedComesBackAndItsAnswerFilesTheVisitOnce() {
        val car = records.car()
        binder.assets.recordReading(car, HIGHER_READING, ReadingSource.PERSON, at = Instant.now().minusSeconds(MONTH))
        records.open(AppRoute.AddVisit(car.id)).use { scenario ->
            screen.type("Kilometraj", LOWER_READING)
            screen.type("Total", "350")
            screen.tap(SAVE_VISIT)
            val asked = hasText(LOWER_COUNTER, substring = true)
            screen.waitFor("the question about the counter") { screen.exists(asked) }
            scenario.recreate()
            screen.waitFor("the question again") { screen.exists(asked) }
            screen.tap(ANSWERS.first { screen.exists(hasText(it) and hasClickAction()) })
            screen.waitFor("the visit filed") { records.visits(car) == 1 }
            screen.waitFor("the form to close") { !screen.exists(hasText(SAVE_VISIT)) }
            assertEquals(1, records.visits(car))
        }
    }

    @Test
    fun amRezolvatFromUrmeazaComesBackOnTheCycleTapped() {
        val (_, deadline) = records.carWithDeadline()
        records.open(AppRoute.Upcoming).use { scenario ->
            screen.tapCompletionOnRow(deadline.title)
            screen.type("Notă", NOTE)
            scenario.recreate()
            screen.waitFor("„Am rezolvat” made again") { screen.exists(hasSetTextAction() and hasText(NOTE)) }
            screen.tapLast(DONE)
            screen.waitFor("the deadline closed once") { records.completions(deadline) == 1 }
            screen.waitFor("the sheet to close") { !screen.exists(hasSetTextAction() and hasText(NOTE)) }
        }
    }

    @Test
    fun amRezolvatFromTheDeadlinesPageSavedAsTheScreenIsMadeAgainClosesItOnce() {
        val (_, deadline) = records.carWithDeadline()
        records.open(AppRoute.Obligation(deadline.id)).use { scenario ->
            screen.tap(DONE)
            screen.type("Notă", NOTE)
            screen.tapLast(DONE)
            scenario.recreate()
            screen.waitFor("the deadline closed") { records.completions(deadline) == 1 }
            screen.waitFor("the sheet to close") { !screen.exists(hasSetTextAction() and hasText(NOTE)) }
            assertEquals(1, records.completions(deadline))
        }
    }

    @Test
    fun aCodeTypedUnderDateImportanteComesBackAndIsNotInTheSavedState() {
        val car = records.car()
        val saved = SavedStates()
        records.open(AppRoute.Asset(car.id)).use { scenario ->
            screen.tap("Adaugă un rând")
            // A row named like a code is kept as one, its field hidden like a PIN.
            screen.type("Ce este", CODE_NAME)
            screen.type("Codul", CODE)
            saved.watching(scenario) { scenario.recreate() }

            screen.waitFor("the row made again") { screen.exists(hasSetTextAction() and hasText(CODE_NAME)) }
            screen.tapDescribed("Arată")
            screen.waitFor("the code typed, shown") { screen.exists(hasSetTextAction() and hasText(CODE)) }
            assertFalse("the code isn't in the saved state", saved.holds(CODE))
            assertFalse("the row's name isn't in the saved state", saved.holds(CODE_NAME))
        }
    }

    /**
     * Writes [words] as a row of the visit's own work: a car's service asks what was done, not a note.
     * Its „Adaugă un rând” is the form's, the last one: the car's page under it has one of its own.
     */
    private fun FormOnScreen.writeWork(words: String) {
        tapLast("Adaugă un rând")
        type("Ce s-a lucrat", words)
    }

    private companion object {
        /** Typed into a form: found again after the screen is made again, never in its saved state. */
        const val NOTE = "Revizie cod RV7319"
        const val CODE_NAME = "Cod alarmă"
        const val CODE = "Poarta RV7319"
        const val REMOVE_PAPER = "Scoate poza"
        const val SAVE_VISIT = "Salvează vizita"
        const val DONE = "Am rezolvat"
        const val LOWER_COUNTER = "Kilometrajul e mai mic"
        const val HIGHER_READING = 120_000.0
        const val LOWER_READING = "100000"
        val ANSWERS = listOf("Corectează citirea veche", "Contor nou", "Era o estimare", "Lasă citirea veche")
        const val MONTH = 30L * 24 * 60 * 60
    }
}
