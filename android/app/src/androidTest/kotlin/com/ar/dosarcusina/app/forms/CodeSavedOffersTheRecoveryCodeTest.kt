package com.ar.dosarcusina.app.forms

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.paths.OnThePhone
import com.ar.dosarcusina.app.security.codes.CodeVault
import com.ar.dosarcusina.app.security.codes.RecoveryStatus
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.keptFacts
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

/**
 * The first code saved through a form, on a phone with no screen lock, offers the recovery code once the
 * form has closed: „Păstrează codul de recuperare” opens over the shell, the code shows at once, „L-am
 * notat” closes it, and it doesn't come back for the next code saved. It runs against the debug build and
 * the release build shrunk as Google Play gets it.
 */
@RunWith(AndroidJUnit4::class)
class CodeSavedOffersTheRecoveryCodeTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var binder: OpenBinder
    private lateinit var records: FormRecords
    private val screen by lazy { FormOnScreen(compose) }
    private val vault get() = binder.sealer as CodeVault

    @Before
    fun openTheBinder() {
        binder = OnThePhone.binder()
        records = FormRecords(binder)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            OnThePhone.graph.preferences[PREF_ONBOARDING_DONE] = JsonPrimitive(true)
        }
        OnThePhone.waitFor("the codes' keys", state = { "${vault.recovery.status.value}" }) {
            vault.recovery.status.value is RecoveryStatus.Kept
        }
    }

    @Test
    fun theFirstCodeSavedOffersTheRecoveryCodeOnceTheFormClosedAndOnlyOnce() {
        assertEquals("A phone where the code isn't noted yet", RecoveryStatus.Kept(codeSeen = false), status())
        val car = records.car()
        records.open(AppRoute.Asset(car.id)).use {
            saveACode(car, "Cod poartă")
            screen.waitFor("the recovery code's sheet") { screen.exists(hasText(KEEP)) }
            assertFalse("The form closed first", screen.exists(hasText(CODE_FIELD)))
            screen.waitFor("the code, shown at once on a phone with no screen lock") {
                screen.exists(SHOWS_A_CODE) && screen.exists(hasText(NOTED) and isEnabled())
            }
            screen.tap(NOTED)
            screen.waitFor("the sheet to close") { !screen.exists(hasText(KEEP)) }
            assertEquals(RecoveryStatus.Kept(codeSeen = true), status())

            saveACode(car, "Cod alarmă")
            screen.waitFor("the second code saved") { codes(car) == 2 }
            compose.waitForIdle()
            assertFalse("Offered once", screen.exists(hasText(KEEP)))
        }
    }

    /**
     * A secret row under Date importante, written and saved as a person does: a name that names what a
     * code opens (a gate, an alarm) turns „Cod secret” on by itself; „cod” alone doesn't.
     */
    private fun saveACode(car: Asset, label: String) {
        screen.tap(ADD_ROW)
        screen.type(LABEL_FIELD, label)
        screen.type(CODE_FIELD, "0000")
        screen.tapLast(SAVE)
        screen.waitFor("the row saved") { codes(car) >= 1 && !screen.exists(hasText(CODE_FIELD)) }
    }

    private fun status(): RecoveryStatus = vault.recovery.status.value

    private fun codes(car: Asset): Int {
        binder.refreshSnapshot()
        val stored = binder.snapshot.value.all(Tables.assets).single { it.id == car.id }
        return stored.keptFacts.items.count { it.isSecret }
    }

    private companion object {
        const val KEEP = "Păstrează codul de recuperare"
        const val NOTED = "L-am notat"
        const val ADD_ROW = "Adaugă un rând"
        const val LABEL_FIELD = "Ce este"
        const val CODE_FIELD = "Codul"
        const val SAVE = "Salvează"

        /** A recovery code as the sheet shows it: six groups of four letters and digits. */
        val SHOWS_A_CODE = SemanticsMatcher("shows a recovery code") { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any {
                Regex("[0-9A-Z]{4}( [0-9A-Z]{4}){5}").matches(it.text)
            }
        }
    }
}
