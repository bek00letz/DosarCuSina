package com.ar.dosarcusina.app.forms

import android.content.Context
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ar.dosarcusina.app.ai.AIClient
import com.ar.dosarcusina.app.ai.AIProvider
import com.ar.dosarcusina.app.ai.AIReadingMode
import com.ar.dosarcusina.app.ai.AISettingsStore
import com.ar.dosarcusina.app.ai.HttpResponse
import com.ar.dosarcusina.app.paths.OnThePhone
import com.ar.dosarcusina.app.paths.PlaceholderPdf
import com.ar.dosarcusina.app.share.InboxItem
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.LessonBook
import com.ar.dosarcusina.ui.capture.CapturePayload
import com.ar.dosarcusina.ui.capture.CapturePortsRegistry
import com.ar.dosarcusina.ui.capture.CaptureProcessingPort
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.PREF_ONBOARDING_DONE
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * A capture's review opened from De verificat comes back as it was left when Android makes the
 * screen again: what was typed is still there, and the AI provider is asked once, not again for the
 * screen made anew. The paper is a placeholder invoice put in De verificat as a share puts it there.
 */
@RunWith(AndroidJUnit4::class)
class ReviewComesBackTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var records: FormRecords
    private val screen by lazy { FormOnScreen(compose) }
    private val shared = mutableListOf<UUID>()

    @Before
    fun openTheBinder() {
        records = FormRecords(OnThePhone.binder())
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            OnThePhone.graph.preferences[PREF_ONBOARDING_DONE] = JsonPrimitive(true)
        }
    }

    @After
    fun takeOutWhatWasShared() {
        shared.forEach(OnThePhone.graph.inbox::remove)
    }

    @Test
    fun aReviewOpenedFromDeVerificatComesBackWithWhatWasTyped() {
        val name = share()
        records.open(AppRoute.Intake).use { scenario ->
            openReview(name)
            screen.type(DOCUMENT_NAME, TYPED)
            scenario.recreate()

            screen.waitFor("the review made again with what was typed") { screen.exists(typed) }
        }
    }

    @Test
    fun theAIProvidersAnswerIsAskedForOnceThroughARebuild() {
        val requests = AtomicInteger()
        val answer = OnThePhone.fixture("ai/gemini.json")
        val phone = CapturePortsRegistry.processingPort
        val network = CapturePortsRegistry.aiClient
        val settings = AISettingsStore.forGraph(OnThePhone.app, OnThePhone.graph.preferences)
        val provider = settings.provider
        val mode = settings.readingMode
        CapturePortsRegistry.processingPort = Weak(phone)
        CapturePortsRegistry.aiClient = AIClient {
            requests.incrementAndGet()
            HttpResponse(HTTP_OK, answer)
        }
        settings.provider = AIProvider.GEMINI
        check(settings.saveKey(KEY, AIProvider.GEMINI)) { "the placeholder key is kept" }
        settings.readingMode = AIReadingMode.AUTOMATIC_WHEN_WEAK
        try {
            val name = share()
            records.open(AppRoute.Intake).use { scenario ->
                openReview(name)
                screen.waitFor("the AI provider to be asked") { requests.get() > 0 }
                screen.type(DOCUMENT_NAME, TYPED)
                scenario.recreate()

                screen.waitFor("the review made again with what was typed") { screen.exists(typed) }
                assertEquals("the AI provider is asked once", 1, requests.get())
            }
        } finally {
            settings.deleteKey(AIProvider.GEMINI)
            settings.provider = provider
            settings.readingMode = mode
            CapturePortsRegistry.aiClient = network
            CapturePortsRegistry.processingPort = phone
        }
    }

    private val typed = hasSetTextAction() and hasText(TYPED, substring = true)

    /** A placeholder invoice in De verificat, as a share leaves it; its name, as its row says it. */
    private fun share(): String {
        val inbox = OnThePhone.graph.inbox
        val name = "factura-gaz-${UUID.randomUUID().toString().take(NAME_DIGITS)}"
        val received = File(OnThePhone.app.cacheDir, "$name.pdf").apply { writeBytes(PlaceholderPdf.invoice()) }
        val staging = inbox.makeStagingFolder()
        val file = inbox.stage(received, staging, 0)
        shared += inbox.commit(staging, InboxItem.Payload.PDF, listOf(file), "$name.pdf").id
        return name
    }

    /** Opens the review of the row named [name] in De verificat, as a person taps it. */
    private fun openReview(name: String) {
        val row = hasClickAction() and hasText(name, substring = true)
        screen.waitFor("the row of „$name”") { screen.exists(row) }
        compose.onAllNodes(row)[0].apply { runCatching { performScrollTo() } }.performClick()
        screen.waitFor("the review") { screen.exists(hasSetTextAction() and hasText(DOCUMENT_NAME, substring = true)) }
    }

    /** The phone's own reading, with little certainty about what the paper is: weak, so the AI provider reads it. */
    private class Weak(private val phone: CaptureProcessingPort) : CaptureProcessingPort by phone {
        override suspend fun process(
            context: Context,
            payload: CapturePayload,
            ownerId: UUID?,
            lessons: LessonBook,
        ): CaptureResult = phone.process(context, payload, ownerId, lessons).copy(kindConfidence = WEAK)
    }

    private companion object {
        const val DOCUMENT_NAME = "Numele documentului"
        const val TYPED = " gaz RV7319"
        /** Placeholder words where a key goes: never a real one, and never shaped like one. */
        const val KEY = "cheie-exemplu"
        const val HTTP_OK = 200
        const val WEAK = 0.4
        const val NAME_DIGITS = 4
    }
}
