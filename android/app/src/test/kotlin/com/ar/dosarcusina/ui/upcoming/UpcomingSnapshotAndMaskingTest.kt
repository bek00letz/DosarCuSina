package com.ar.dosarcusina.ui.upcoming

import com.ar.dosarcusina.archive.v3.CategoryBehavior
import com.ar.dosarcusina.archive.v3.ComponentDefinition
import com.ar.dosarcusina.archive.v3.FieldSection
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.archive.v3.ObligationBlueprint
import com.ar.dosarcusina.catalog.BuiltInBlueprints
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.catalog.MemberFields
import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.core.attention.CalmNote
import com.ar.dosarcusina.core.deadlines.HistoryKind
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.KeptList
import com.ar.dosarcusina.core.values.KeptObject
import com.ar.dosarcusina.core.values.ObligationKind
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.BinderStore
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.UnitOfWork
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.locks.CategoryLocks
import com.ar.dosarcusina.store.locks.SectionLocks
import com.ar.dosarcusina.store.repairs.DataRepairCenter
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.withDefinition
import com.ar.dosarcusina.store.schema.withKeptValues
import com.ar.dosarcusina.store.sections.BonusMalusClass
import com.ar.dosarcusina.store.templates.TemplateStore
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.math.BigDecimal
import java.nio.file.Path
import java.time.ZoneId
import java.util.UUID

class UpcomingSnapshotAndMaskingTest {
    private val zone: ZoneId = ZoneId.of("Europe/Bucharest")
    private val today = CalendarDay(2026, 6, 1)

    private fun setupStore(tempDir: Path): Triple<BinderStore, CategoryLocks, UnitOfWork> {
        val files = tempDir.resolve("files").toFile().apply { mkdirs() }
        val store = BinderStore.inMemory(files, SectionLocks(file = null))
        val locks = CategoryLocks(store.locks, Catalog.builtIn)
        val unit = UnitOfWork(store, locks, PersistenceLog {}, clock = { today.noon(zone) })
        unit.perform { step ->
            for (def in Catalog.builtIn.all) {
                step.insert(
                    CategoryTemplate(key = def.key).withDefinition(
                        KeptList.made(def.sections, FieldSection.codec, FieldSection::key),
                        KeptList.made(def.blueprints, ObligationBlueprint.codec, ObligationBlueprint::key),
                        KeptList.made(def.components, ComponentDefinition.codec, ComponentDefinition::key),
                        KeptObject.made(def.behavior, CategoryBehavior.codec)
                            .omitted(CategoryBehavior::isStandard),
                    ),
                )
            }
        }
        return Triple(store, locks, unit)
    }

    private fun readSnap(store: BinderStore): BinderSnapshot =
        runBlocking { store.reading(BinderSnapshot::read) }

    private fun lockCategory(store: BinderStore, unit: UnitOfWork, locks: CategoryLocks, key: String) {
        val template = readSnap(store).all(Tables.templates).first { it.key == key }
        TemplateStore(unit, locks).setSensitive(template, isSensitive = true)
    }

    private fun binderLocks(snap: BinderSnapshot, locks: CategoryLocks): BinderLocks =
        BinderLocks.of(snap.all(Tables.templates), snap.all(Tables.assets).map { it.templateKey }, locks)

    private data class VehicleSeed(val overdue: UUID, val later: UUID, val paused: UUID, val snoozed: UUID)

    private fun seedVehicleDeadlines(unit: UnitOfWork): VehicleSeed {
        lateinit var seed: VehicleSeed
        unit.perform { step ->
            val car = step.insert(Asset(name = "VW Golf 2018", templateKey = BuiltInTemplates.Key.VEHICLE))
            val overdue = step.insert(
                Obligation(
                    title = "ITP", kindRaw = ObligationKind.LEGAL.raw, blueprintKey = BuiltInBlueprints.VEHICLE_ITP,
                    dueDayISO = today.addingDays(-2).isoString, asset = car.pk,
                ),
            ).id
            val later = step.insert(
                Obligation(
                    title = "Rovinietă", kindRaw = ObligationKind.PAYMENT.raw,
                    blueprintKey = BuiltInBlueprints.VEHICLE_VIGNETTE, dueDayISO = today.addingDays(60).isoString,
                    asset = car.pk, estimatedCostAmount = BigDecimal("140"), estimatedCostCurrency = "RON",
                ),
            ).id
            val paused = step.insert(
                Obligation(
                    title = "Revizie", kindRaw = ObligationKind.MAINTENANCE.raw,
                    dueDayISO = today.addingDays(5).isoString, statusRaw = ObligationStatus.PAUSED.raw, asset = car.pk,
                ),
            ).id
            val snoozed = step.insert(
                Obligation(
                    title = "Schimb roți", kindRaw = ObligationKind.MAINTENANCE.raw,
                    dueDayISO = today.isoString, snoozedUntilISO = today.addingDays(4).isoString, asset = car.pk,
                ),
            ).id
            seed = VehicleSeed(overdue, later, paused, snoozed)
        }
        return seed
    }

    @Test
    fun groupsUrgencyAndMasksLockedCategories(@TempDir tempDir: Path) {
        val (store, locks, unit) = setupStore(tempDir)
        val seed = seedVehicleDeadlines(unit)
        lockCategory(store, unit, locks, BuiltInTemplates.Key.VEHICLE)
        val snap = readSnap(store)
        val state = UpcomingSnapshotBuilder.build(
            snap, binderLocks(snap, locks), DataRepairCenter.State(), today, zone,
        )

        assertEquals(listOf(seed.overdue), state.digest.now.map { it.id })
        assertEquals(listOf(seed.later), state.laterEntries.map { it.id })
        assertEquals(setOf(seed.paused, seed.snoozed), state.hiddenEntries.map { it.id }.toSet())
        assertEquals(1, state.lockedCategoriesCount)

        val overdueRow = state.rowsById.getValue(seed.overdue)
        assertTrue(overdueRow.isMasked(isUnlocked = false))
        assertEquals("Termen protejat", overdueRow.displayTitle(isUnlocked = false))
        assertEquals("Secțiune protejată", overdueRow.displaySectionName(isUnlocked = false))
        assertNull(overdueRow.displaySubtitle(isUnlocked = false, today = today))
        assertFalse(overdueRow.isMasked(isUnlocked = true))
        assertEquals("ITP", overdueRow.displayTitle(isUnlocked = true))
        assertEquals("VW Golf 2018", overdueRow.displaySectionName(isUnlocked = true))
    }

    private fun seedPolicyFacts(unit: UnitOfWork): Pair<UUID, UUID> {
        var ids = Pair(UUID.randomUUID(), UUID.randomUUID())
        unit.perform { step ->
            val member = step.insert(
                Asset(name = "Ana Popescu", templateKey = BuiltInTemplates.Key.MEMBER).withKeptValues(
                    KeptObject.made(
                        FieldValues(
                            mapOf(MemberFields.BONUS_MALUS to FieldValue.Text(BonusMalusClass.storedKey("B8"))),
                        ),
                        FieldValues.codec,
                    ),
                ),
            )
            val car = step.insert(
                Asset(name = "VW Golf 2018", templateKey = BuiltInTemplates.Key.VEHICLE, parent = member.pk)
                    .withKeptValues(
                        KeptObject.made(
                            FieldValues(
                                mapOf(
                                    "vehicle.insurer" to FieldValue.Text("Allianz Țiriac"),
                                    "vehicle.policyNumber" to FieldValue.Text("RCA/2026/001"),
                                    "vehicle.claimsPhone" to FieldValue.Text("0212000000"),
                                    "vehicle.policyholder" to FieldValue.Text("Ana Popescu"),
                                ),
                            ),
                            FieldValues.codec,
                        ),
                    ),
            )
            step.insert(
                Attachment(title = "Talon B-123-ABC", fileName = "talon.pdf", kindRaw = "registration", asset = car.pk),
            )
            val itpId = step.insert(
                Obligation(
                    title = "ITP", kindRaw = ObligationKind.LEGAL.raw, blueprintKey = BuiltInBlueprints.VEHICLE_ITP,
                    dueDayISO = today.addingDays(10).isoString, asset = car.pk,
                ),
            ).id
            val rcaId = step.insert(
                Obligation(
                    title = "RCA", kindRaw = ObligationKind.INSURANCE.raw, blueprintKey = BuiltInBlueprints.VEHICLE_RCA,
                    dueDayISO = today.addingDays(20).isoString, asset = car.pk,
                ),
            ).id
            ids = itpId to rcaId
        }
        return ids
    }

    private fun seedMissingBill(unit: UnitOfWork): UUID {
        var subId = UUID.randomUUID()
        unit.perform { step ->
            val sub = step.insert(
                Asset(name = "ENGIE Romania S.A.", templateKey = BuiltInTemplates.Key.SUBSCRIPTION).withKeptValues(
                    KeptObject.made(
                        FieldValues(
                            mapOf(
                                SubscriptionFields.SERVICE to FieldValue.Text("service.gas"),
                                SubscriptionFields.CYCLE to FieldValue.Text("billing.monthly"),
                            ),
                        ),
                        FieldValues.codec,
                    ),
                ),
            )
            step.insert(
                HistoryEntry(
                    kindRaw = HistoryKind.PAYMENT.raw, title = "Factură gaze",
                    occurredAt = CalendarDay(2026, 3, 5).noon(zone),
                    totalCostAmount = BigDecimal("210"), totalCostCurrency = "RON", asset = sub.pk,
                ),
            )
            step.insert(
                HistoryEntry(
                    kindRaw = HistoryKind.PAYMENT.raw, title = "Factură gaze",
                    occurredAt = CalendarDay(2026, 4, 5).noon(zone),
                    totalCostAmount = BigDecimal("180"), totalCostCurrency = "RON", asset = sub.pk,
                ),
            )
            subId = sub.id
        }
        return subId
    }

    @Test
    fun detectsMissingBillsAndPolicyFactsAndRequirements(@TempDir tempDir: Path) {
        val (store, locks, unit) = setupStore(tempDir)
        val (itpId, rcaId) = seedPolicyFacts(unit)
        val subId = seedMissingBill(unit)
        val snap = readSnap(store)
        val state = UpcomingSnapshotBuilder.build(
            snap, binderLocks(snap, locks), DataRepairCenter.State(), today, zone,
        )

        val missingBill = state.calmNotes.filterIsInstance<CalmNote.MissingBill>().single()
        assertEquals(subId, missingBill.sectionId)
        assertTrue(UpcomingWording.calmTitle(missingBill, state.sectionNames).contains("ENGIE Romania S.A."))

        val rcaFacts = DeadlinePageFacts.of(snap, snap.all(Tables.obligations).first { it.id == rcaId }, zone)
        assertTrue(rcaFacts.isInsurance)
        assertTrue(rcaFacts.policyRows.any { row -> row.label == "Asigurător" && row.value == "Allianz Țiriac" })
        assertTrue(rcaFacts.policyRows.any { row -> row.label == "Clasă bonus-malus" && row.value == "B8" })

        val reqs = ObligationRequirements.list(snap, snap.all(Tables.obligations).first { it.id == itpId })
        assertTrue(reqs.first { item -> item.title.contains("talonul") }.inBinder)
        assertFalse(reqs.first { item -> item.title.contains("RCA") }.inBinder)

        lockCategory(store, unit, locks, BuiltInTemplates.Key.SUBSCRIPTION)
        val lockedSnap = readSnap(store)
        val lockedState = UpcomingSnapshotBuilder.build(
            lockedSnap, binderLocks(lockedSnap, locks), DataRepairCenter.State(), today, zone,
        )
        val lockedNote = lockedState.calmNotes.single()
        assertEquals("O factură n-a venit încă", UpcomingWording.calmTitle(lockedNote, lockedState.sectionNames, false))
        assertTrue(UpcomingWording.calmTitle(lockedNote, lockedState.sectionNames, true).contains("ENGIE Romania S.A."))
    }
}
