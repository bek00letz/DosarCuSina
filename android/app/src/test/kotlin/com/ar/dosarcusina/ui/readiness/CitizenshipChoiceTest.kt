package com.ar.dosarcusina.ui.readiness

import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.app.sideeffects.WidgetUpdater
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.core.readiness.TravelData
import com.ar.dosarcusina.store.DatabaseBuilders
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.templates.byKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant
import java.util.UUID

/** A citizenship chosen from a trip's checklist joins the ones kept on the person ([keepCitizenship]). */
class CitizenshipChoiceTest {
    @TempDir
    lateinit var root: File

    private val data = TravelData.builtIn

    @Test
    fun `two citizenships chosen one after the other are both kept, in the list's order`() = withPerson { binder, id ->
        val (first, second) = data.citizenship.options.map { it.key }
        keepCitizenship(binder, id, second)
        keepCitizenship(binder, id, first)

        assertEquals(FieldValue.Choices(listOf(first, second)), person(binder, id)?.kept())
    }

    @Test
    fun `one kept already changes nothing`() = withPerson { binder, id ->
        val only = data.citizenship.options.first().key
        keepCitizenship(binder, id, only)
        val changed = person(binder, id)?.updatedAt
        keepCitizenship(binder, id, only)

        assertEquals(changed, person(binder, id)?.updatedAt)
    }

    @Test
    fun `a person gone meanwhile is left gone`() = withPerson { binder, _ ->
        val gone = UUID.randomUUID()
        keepCitizenship(binder, gone, data.citizenship.options.first().key)

        assertNull(person(binder, gone))
    }

    private fun Asset.kept(): FieldValue? = keptValues.value[data.keys.citizenship]

    private fun person(binder: OpenBinder, id: UUID): Asset? =
        binder.snapshot.value.all(Tables.assets).firstOrNull { it.id == id }

    private fun withPerson(check: (OpenBinder, UUID) -> Unit) = runBlocking {
        var now = Instant.parse("2026-11-26T09:00:00Z")
        val graph = AppGraph(
            places = AppPlaces.under(files = File(root, "files"), cache = File(root, "cache")),
            databases = DatabaseBuilders.JVM,
            log = PhoneLog { },
            preferencesWriter = { it.run() },
            sealer = KeystoreSecretSealer.ephemeral(),
            widgetUpdater = WidgetUpdater.NO_OP,
            // Each step a second after the one before, so a change shows in the record's time.
            clock = { now.also { now = it.plusSeconds(1) } },
        )
        val appScope = CoroutineScope(SupervisorJob())
        graph.start(appScope).join()
        val binder = checkNotNull(graph.ready())
        val people = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.MEMBER)
        check(binder, binder.assets.create("Ana Popescu", people, FieldValues()).id)
        binder.close()
        appScope.cancel()
    }
}
