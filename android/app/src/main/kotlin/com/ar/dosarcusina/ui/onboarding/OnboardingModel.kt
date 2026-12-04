package com.ar.dosarcusina.ui.onboarding

/** Calm 3-step first-run onboarding state. */
enum class OnboardingStep {
    WELCOME,
    PROTECTION,
    START,
}

/** What the person chose for starting their binder on step 3 of [OnboardingFlow]. */
enum class OnboardingStartChoice {
    EXAMPLES,
    ADD_FIRST,
    EMPTY,
}

/** Pure navigation and option state for [OnboardingFlow], testable without Compose. */
data class OnboardingState(
    val step: OnboardingStep = OnboardingStep.WELCOME,
    val appLockEnabled: Boolean = false,
    val isApplying: Boolean = false,
    val errorMessage: String? = null,
) {
    fun next(): OnboardingState = when (step) {
        OnboardingStep.WELCOME -> copy(step = OnboardingStep.PROTECTION, errorMessage = null)
        OnboardingStep.PROTECTION -> copy(step = OnboardingStep.START, errorMessage = null)
        OnboardingStep.START -> this
    }

    fun previous(): OnboardingState = when (step) {
        OnboardingStep.WELCOME -> this
        OnboardingStep.PROTECTION -> copy(step = OnboardingStep.WELCOME, errorMessage = null)
        OnboardingStep.START -> copy(step = OnboardingStep.PROTECTION, errorMessage = null)
    }

    val canGoBack: Boolean get() = step != OnboardingStep.WELCOME
}
