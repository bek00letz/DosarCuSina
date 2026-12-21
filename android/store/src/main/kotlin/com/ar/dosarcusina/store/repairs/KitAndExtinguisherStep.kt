package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.archive.v3.ObligationBlueprint
import com.ar.dosarcusina.catalog.BuiltInBlueprints
import com.ar.dosarcusina.catalog.precision
import com.ar.dosarcusina.catalog.remindersFor
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.NameBasedId
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.core.values.StoredDay
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.obligations.DeadlineMutations
import com.ar.dosarcusina.store.obligations.dueDay
import com.ar.dosarcusina.store.obligations.status
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.keptBlueprints
import com.ar.dosarcusina.store.schema.keptReminders
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.schema.withKeptReminders
import java.util.UUID

/**
 * A car's kit and extinguisher, apart, as the iOS app's `KitAndExtinguisherStep`
 * (ios/DosarCuSina/Services/Repairs/KitAndExtinguisherStep.swift).
 *
 * Before catalog 28 a car had one deadline, „Trusă medicală și stingător”, for two things that expire on
 * different dates. Catalog 28 keeps its key ([BuiltInBlueprints.VEHICLE_KIT]) for the kit and adds
 * „Stingător” ([BuiltInBlueprints.VEHICLE_EXTINGUISHER]), each with its own date. A car with a kit
 * deadline still open and no extinguisher deadline is offered the extinguisher, on the kit's date, its
 * kit deadline taking the kit's name. Nothing changes until the person says so: nothing was saved
 * wrongly, so its findings are suggestions ([isSuggestion]), one calm note in Urmează.
 *
 * The same on every device and on both apps: the extinguisher's id is worked out from the kit deadline's
 * id ([extinguisherId]), so two devices that each add it keep one record (the copies meet), and nothing
 * is offered while the binder may still be arriving (`CloudArrival`; on Android nothing arrives from
 * elsewhere yet, so the binder is always whole). Examples are left as they are. The kit's date stays as
 * stored.
 */
object KitAndExtinguisherStep : DataRepairStep {
    override val id = DataRepairStepId.KIT_AND_EXTINGUISHER
    override val group = DataRepairGroup.KIT_AND_EXTINGUISHER
    override val isSuggestion = true
    override val applyVerb = ApplyVerb.ADD

    /** A car's kit deadline with no extinguisher beside it, and the two blueprints of its category. */
    private class Candidate(
        val kit: Obligation,
        val car: Asset,
        val kitBlueprint: ObligationBlueprint,
        val extinguisher: ObligationBlueprint,
    )

    /** The extinguisher a kit deadline is split into: one id for it on every device and on both apps. */
    fun extinguisherId(kitId: UUID): UUID = NameBasedId.make("kit-extinguisher", listOf(kitId.toString().lowercase()))

    private fun candidates(view: BinderView): List<Candidate> {
        val categories = RepairReading.categories(view)
        val obligations = view.all(Tables.obligations)
        val assets = view.all(Tables.assets).associateBy { it.pk }
        return obligations
            .filter { it.blueprintKey == BuiltInBlueprints.VEHICLE_KIT }
            .filter { it.status == ObligationStatus.ACTIVE && !it.isExample }
            .mapNotNull { kit ->
                val car = kit.asset?.let(assets::get)?.takeUnless { it.isExample } ?: return@mapNotNull null
                val blueprints = categories[car.templateKey]?.keptBlueprints?.items.orEmpty()
                val kitBlueprint = blueprints.firstOrNull { it.key == BuiltInBlueprints.VEHICLE_KIT }
                val extinguisher = blueprints.firstOrNull { it.key == BuiltInBlueprints.VEHICLE_EXTINGUISHER }
                val hasExtinguisher = obligations.any {
                    it.asset == car.pk && it.blueprintKey == BuiltInBlueprints.VEHICLE_EXTINGUISHER
                }
                if (kitBlueprint == null || extinguisher == null || hasExtinguisher) null
                else Candidate(kit, car, kitBlueprint, extinguisher)
            }
            .sortedWith(compareBy<Candidate> { it.car.name }.thenBy { RepairReading.key(it.kit.id) })
    }

    override fun findings(scan: DataRepairScan): List<DataRepairFinding> = candidates(scan.view).map { found ->
        val due = found.kit.dueDay(scan.context.zone)
        DataRepairFinding(
            DataRepairFinding.id(id, RepairReading.key(found.kit.id)),
            id,
            DataRepairSubject.KitAndExtinguisher(found.kit.id, found.car.name, due, found.extinguisher.precision),
        )
    }

    override fun apply(findings: List<DataRepairFinding>, step: Step, context: DataRepairContext) {
        val approved = findings.mapNotNullTo(mutableSetOf()) {
            (it.subject as? DataRepairSubject.KitAndExtinguisher)?.kitId
        }
        val today = CalendarDay.of(context.now, context.zone)
        // Checked again: still open, and still no extinguisher on the car.
        for (found in candidates(step)) {
            if (found.kit.id !in approved) continue
            val kit = step.row(Tables.obligations, found.kit.pk) ?: continue
            val values = found.car.keptValues.value
            var renamed = kit.copy(title = found.kitBlueprint.title)
            if (!kit.remindersCustomized) {
                val usual = found.kitBlueprint.remindersFor(values)
                renamed = renamed.withKeptReminders(renamed.keptReminders.replacingValue(usual))
            }
            step.update(renamed)
            val made = DeadlineMutations.makeObligation(
                step, found.extinguisher, found.car, kit.dueDay(context.zone), today, context.now, context.builtIns,
            )
            // Its own id on every device, and the date the person typed for both, as it is stored.
            val dueDayISO = kit.dueDayISO.ifEmpty { StoredDay.text(kit.dueDay(context.zone)) }
            step.update(made.copy(id = extinguisherId(kit.id), dueDayISO = dueDayISO))
        }
    }
}
