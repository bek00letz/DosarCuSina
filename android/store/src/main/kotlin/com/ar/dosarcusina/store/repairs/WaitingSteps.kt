package com.ar.dosarcusina.store.repairs

/**
 * A step of the iOS registry whose rule needs what this app doesn't have yet: it holds its place,
 * its id, its group and how it runs, and finds nothing until it is ported. All 32 registry steps
 * are now active; none remain waiting.
 */
class WaitingStep internal constructor(
    override val id: DataRepairStepId,
    override val group: DataRepairGroup,
    /** What its port needs first, for whoever ports it. */
    val waitsFor: String,
    override val runsByItself: Boolean = false,
    override val isSuggestion: Boolean = false,
    override val applyVerb: ApplyVerb = ApplyVerb.CORRECT,
) : DataRepairStep

/** No repair steps remain waiting. */
object WaitingSteps
