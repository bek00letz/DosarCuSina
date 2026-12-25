package com.ar.dosarcusina.ui.dosar

import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.core.deadlines.HistoryKind
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.store.DatabaseBuilders
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.history.HistoryRecord
import com.ar.dosarcusina.store.templates.byKey
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.time.Instant
import java.time.temporal.ChronoUnit

/** A section's Bani writes what was spent as the app writes money: „350 de lei”, never „350 RON”. */
class MoneyPocketTest {
    @TempDir
    lateinit var tempDir: File

    private val now = Instant.parse("2026-11-10T07:00:00Z")

    private fun openBinder(): OpenBinder {
        val places = AppPlaces.under(File(tempDir, "files"), File(tempDir, "cache"))
        val graph = AppGraph(
            places = places,
            databases = DatabaseBuilders.JVM,
            log = PhoneLog {},
            preferencesWriter = { it.run() },
            sealer = KeystoreSecretSealer.ephemeral(),
        ) { now }
        val state = graph.open()
        assertInstanceOf(BinderState.Ready::class.java, state)
        return (state as BinderState.Ready).binder
    }

    @Test
    fun `what a car cost is written in lei`() {
        val binder = openBinder()
        try {
            val vehicle = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
            val car = binder.assets.create("VW Golf 2018", vehicle, FieldValues())
            val repair = HistoryRecord(
                kind = HistoryKind.REPAIR,
                title = "Reparație",
                occurredAt = now.minus(10, ChronoUnit.DAYS),
                totalCost = Money(BigDecimal("350")),
            )
            binder.history.record(car, repair)
            binder.refreshSnapshot()
            val snap = binder.snapshot.value
            val section = requireNotNull(snap.row(Tables.assets, car.pk))

            val rows = MoneyPocket.facts(snap, section, DosarSnapshotQueries.categoryFields(snap, section), now)

            assertEquals(listOf(MoneyFactRow("În ultimul an", "350\u00A0de\u00A0lei")), rows)
        } finally {
            runBlocking { binder.close() }
        }
    }
}
