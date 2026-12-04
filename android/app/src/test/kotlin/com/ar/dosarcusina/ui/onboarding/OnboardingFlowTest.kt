package com.ar.dosarcusina.ui.onboarding

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class OnboardingFlowTest {
    @Test
    fun `step navigation progresses cleanly and clears errors`() {
        val start = OnboardingState(errorMessage = "Eroare veche")
        assertFalse(start.canGoBack)

        val protection = start.next()
        assertEquals(OnboardingStep.PROTECTION, protection.step)
        assertTrue(protection.canGoBack)
        assertNull(protection.errorMessage)

        val chooseStart = protection.next()
        assertEquals(OnboardingStep.START, chooseStart.step)
        assertEquals(OnboardingStep.START, chooseStart.next().step)

        assertEquals(OnboardingStep.PROTECTION, chooseStart.previous().step)
        assertEquals(OnboardingStep.WELCOME, protection.previous().step)
        assertEquals(OnboardingStep.WELCOME, start.previous().step)
    }

    @Test
    fun `onboarding flow avoids iOS-specific device and cloud terms`() {
        val roots = listOf(
            "app/src/main/kotlin/com/ar/dosarcusina/ui/onboarding/OnboardingFlow.kt",
            "src/main/kotlin/com/ar/dosarcusina/ui/onboarding/OnboardingFlow.kt",
        )
        val file = roots.map(::File).firstOrNull { it.isFile }
        val source = requireNotNull(file) { "OnboardingFlow.kt not found from ${File(".").absolutePath}" }.readText()
        assertFalse(source.contains("iPhone"), "OnboardingFlow must not mention iPhone")
        assertFalse(source.contains("Face ID"), "OnboardingFlow must not mention Face ID")
        assertFalse(source.contains("iCloud"), "OnboardingFlow must not mention iCloud")
    }
}
