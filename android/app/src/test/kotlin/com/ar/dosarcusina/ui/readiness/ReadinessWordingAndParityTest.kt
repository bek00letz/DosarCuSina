package com.ar.dosarcusina.ui.readiness

import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.catalog.MemberFields
import com.ar.dosarcusina.catalog.VehicleFields
import com.ar.dosarcusina.core.readiness.ReadinessArgument
import com.ar.dosarcusina.core.readiness.ReadinessAsset
import com.ar.dosarcusina.core.readiness.ReadinessPhrase
import com.ar.dosarcusina.core.readiness.ReadinessRole
import com.ar.dosarcusina.core.readiness.ReadinessRoute
import com.ar.dosarcusina.core.readiness.ReadinessScenario
import com.ar.dosarcusina.core.readiness.ReadinessSituation
import com.ar.dosarcusina.core.readiness.ReadinessValue
import com.ar.dosarcusina.core.readiness.ReadinessValues
import com.ar.dosarcusina.core.readiness.ReadinessWords
import com.ar.dosarcusina.core.readiness.TravelData
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.store.DatabaseBuilders
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.templates.byKey
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executor

class ReadinessWordingAndParityTest {
    @TempDir
    lateinit var tempDir: File

    @Test
    fun `every readiness phrase renders non-empty romanian text`() {
        val sampleDay = CalendarDay(2027, 5, 3)
        val otherDay = CalendarDay(2027, 6, 1)
        val args = listOf(
            ReadinessArgument.Day(sampleDay),
            ReadinessArgument.Day(otherDay),
        )
        for (phrase in ReadinessPhrase.entries) {
            val phraseArgs = when (phrase) {
                ReadinessPhrase.Text -> listOf(ReadinessArgument.Text("Exemplu"))
                ReadinessPhrase.DocumentType -> listOf(ReadinessArgument.Text("passport"))
                ReadinessPhrase.CancelPolicy -> listOf(ReadinessArgument.Text("RCA"))
                ReadinessPhrase.IdentityMissingPastReturn,
                ReadinessPhrase.ServiceHistoryCount,
                -> listOf(ReadinessArgument.Number(3))
                ReadinessPhrase.IdCardValidPastReturn,
                ReadinessPhrase.PassportInsteadPastReturn,
                ReadinessPhrase.PassportValidPastReturn,
                ReadinessPhrase.IdCardEndsPastReturn,
                ReadinessPhrase.IdentityPassportEndsPastReturn,
                -> listOf(ReadinessArgument.Day(sampleDay), ReadinessArgument.Number(3))
                ReadinessPhrase.OwedWithAmount ->
                    listOf(
                        ReadinessArgument.Day(sampleDay),
                        ReadinessArgument.Amount(Money(BigDecimal(250))),
                    )
                else -> args
            }
            val rendered = ReadinessWording.render(ReadinessWords(phrase, phraseArgs))
            assertTrue(rendered.isNotBlank(), "Phrase $phrase rendered empty")
        }
    }

    @Test
    fun `copy matrix parity for trip sale and claim checklists`() {
        val may3 = CalendarDay(2027, 5, 3)
        val today = CalendarDay(2027, 1, 10)
        val holderId = UUID.randomUUID()
        val carId = UUID.randomUUID()
        val holder = ReadinessAsset(
            id = holderId,
            name = "Ion Popescu",
            templateKey = BuiltInTemplates.Key.MEMBER,
            role = ReadinessRole.HOLDER,
            values = ReadinessValues(mapOf(MemberFields.BONUS_MALUS to ReadinessValue.Text("bonusMalus.b6"))),
        )
        val car = ReadinessAsset(
            id = carId,
            name = "VW Golf 2018",
            templateKey = BuiltInTemplates.Key.VEHICLE,
            role = ReadinessRole.VEHICLE,
            values = ReadinessValues(mapOf(VehicleFields.PLATE to ReadinessValue.Text("B-123-ABC"))),
        )

        val engine = ReadinessBinderMapper.engine()
        val trip = engine.defaultTrip(may3, may3, holderId, listOf(holder, car))
        val tripChecklist = engine.checklist(ReadinessScenario.Trip(trip), listOf(holder, car), today)
        val titles = tripChecklist.items.map { it.title.render() }
        assertTrue("Cetățenia" in titles)

        val saleChecklist = engine.checklist(ReadinessScenario.Sale(carId), listOf(holder, car), today)
        val saleGroups = saleChecklist.groups.map { it.title.render() }
        assertEquals(listOf("Pentru cumpărător", "De achitat înainte", "După vânzare"), saleGroups)
        assertTrue(ReadinessSummaryWording.text(saleChecklist).contains("nu sunt în dosar"))

        val claimChecklist = engine.checklist(ReadinessScenario.Claim(carId), listOf(holder, car), today)
        assertTrue(claimChecklist.policyOptions.isEmpty())
    }

    @Test
    fun `policyholder classes resolve bonus malus by holder name`() {
        val resolver = ReadinessPolicyholderClasses(MemberFields.BONUS_MALUS)
        val people = listOf(
            ReadinessAsset(
                id = UUID.randomUUID(),
                name = "Ion Popescu",
                templateKey = BuiltInTemplates.Key.MEMBER,
                role = ReadinessRole.HOLDER,
                values = ReadinessValues(mapOf(MemberFields.BONUS_MALUS to ReadinessValue.Text("bonusMalus.b6"))),
            ),
        )
        assertEquals("B6", resolver.of("Popescu Ion", people))
        assertNull(resolver.of("Alt Cineva", people))
    }

    @Test
    fun `situations card offers matching situations per category and binder mapper converts room data`() {
        val places = AppPlaces.under(File(tempDir, "files"), File(tempDir, "cache"))
        val sealer = KeystoreSecretSealer.ephemeral()
        val graph = AppGraph(places, DatabaseBuilders.JVM, PhoneLog {}, { it.run() }, sealer) {
            Instant.parse("2026-06-15T09:00:00Z")
        }
        val state = graph.open()
        assertInstanceOf(BinderState.Ready::class.java, state)
        val binder = (state as BinderState.Ready).binder
        try {
            val templates = binder.snapshot.value.all(Tables.templates).byKey()
            assertEquals(
                listOf(ReadinessSituation.TRIP),
                ReadinessBinderMapper.offeredSituations(templates[BuiltInTemplates.Key.MEMBER]),
            )
            assertEquals(
                listOf(ReadinessSituation.SALE, ReadinessSituation.CLAIM),
                ReadinessBinderMapper.offeredSituations(templates[BuiltInTemplates.Key.VEHICLE]),
            )
            assertEquals(
                listOf(ReadinessSituation.CLAIM),
                ReadinessBinderMapper.offeredSituations(templates[BuiltInTemplates.Key.HOME]),
            )

            val memberTemplate = templates.getValue(BuiltInTemplates.Key.MEMBER)
            val created = binder.assets.create(
                name = "Ion Popescu",
                template = memberTemplate,
                values = FieldValues(
                    mapOf(
                        MemberFields.CITIZENSHIP to
                            FieldValue.Choices(listOf(TravelData.builtIn.citizenship.key("RO"))),
                    ),
                ),
            )
            val snap = binder.snapshot.value
            val locks = binder.binderLocks(snap)
            val mapped = ReadinessBinderMapper.map(snap, locks)
            val mappedMember = mapped.first { it.id == created.id }
            assertEquals(ReadinessRole.HOLDER, mappedMember.role)
            assertEquals(
                ReadinessSituation.TRIP.routeFor(created.id),
                ReadinessRoute.Trip(created.id),
            )
        } finally {
            runBlocking { binder.close() }
        }
    }
}
