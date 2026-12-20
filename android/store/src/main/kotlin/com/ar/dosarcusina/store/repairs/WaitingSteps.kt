package com.ar.dosarcusina.store.repairs

/**
 * A step of the iOS registry whose rule needs what this app doesn't have yet: it holds its place,
 * its id, its group and how it runs, and finds nothing until it is ported.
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

/** The iOS steps this app doesn't run yet. */
object WaitingSteps {
    /** A car's kit deadline offered its extinguisher (iOS `KitAndExtinguisherStep`). */
    val kitAndExtinguisher = WaitingStep(
        id = DataRepairStepId.KIT_AND_EXTINGUISHER,
        group = DataRepairGroup.KIT_AND_EXTINGUISHER,
        waitsFor = "the catalog's month-only deadlines (duePrecision) and the extinguisher's blueprint, " +
            "ported with the kit's split",
        isSuggestion = true,
        applyVerb = ApplyVerb.ADD,
    )
}
