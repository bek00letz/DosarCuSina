package com.ar.dosarcusina.catalog

import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.core.documents.DocumentTypeCatalog
import com.ar.dosarcusina.core.urgency.AttentionUrgency
import com.ar.dosarcusina.core.values.CalendarDay
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * Every deadline of the example household, and of the store screenshots' one, looks the same whatever
 * day it loads, as the iOS app's `ExampleHouseholdExportTests.everyDeadlineLooksAsItSays`: each day of a
 * leap year is the day it loads, the 29th of February and the end of every month among them. A
 * declared look ([ExampleDue]) holds on every one; a deadline its section's values date (an expiry, a
 * contract's end) looks the same on all of them.
 */
class ExampleDueTest {
    @ParameterizedTest
    @ValueSource(strings = ["household.json", "screenshots.json"])
    fun everyDeadlineLooksAsItSays(file: String) {
        // The screenshots' household is the debug app's asset, not the catalog's: both are read where
        // the iOS tests write them.
        val text = File(System.getProperty("dosar.shared"), "catalog/examples/$file").readText()
        val sections = ExampleHousehold.read(text).steps.filterIsInstance<ExampleStep.Section>()
        assertTrue(sections.any { it.firstDue.isNotEmpty() }, "$file declares looks")
        sections.forEach(::checkLooks)
    }

    private fun checkLooks(section: ExampleStep.Section) {
        val definition = requireNotNull(Catalog.builtIn.definition(section.category)) { section.ref }
        assertTrue(section.firstDue.keys.all { key -> definition.blueprints.any { it.key == key } }, section.ref)
        val undeclared = HashMap<String, MutableSet<AttentionUrgency>>()
        for (today in runDays) {
            val values = keptValues(section, definition.sections.flatMap { it.fields }, today)
            for (blueprint in definition.blueprints.filter { BlueprintRules.applies(it, values) }) {
                val timing = ExampleDue.Timing.of(blueprint, values)
                val rule = timing.rule
                val due = section.firstDue[blueprint.key]
                val name = "${section.ref} ${blueprint.key} loaded on $today"
                if (due != null) {
                    // A declared look: its day is worked out from the deadline's own rule, on a day it may fall on.
                    val day = requireNotNull(due.day(today, timing)) { "$name never looks ${due.looks}" }
                    assertTrue(timing.fallsOn(day), "$name falls on $day")
                    assertEquals(due.looks, rule(day).urgency(day, today), name)
                } else if (blueprint.isSuggested) {
                    // One its section's values date (an expiry, a contract's end): the same look all year.
                    RecurrenceEngine.firstDue(blueprint, values, today)?.let { day ->
                        undeclared.getOrPut(blueprint.key) { mutableSetOf() } += rule(day).urgency(day, today)
                    }
                }
            }
        }
        undeclared.forEach { (key, looks) -> assertEquals(1, looks.size, "${section.ref} $key looks $looks") }
    }

    private fun keptValues(section: ExampleStep.Section, fields: List<FieldDefinition>, today: CalendarDay) =
        FieldRules.applying(
            FieldValues(section.values.mapValues { (_, value) -> value.on(today) }),
            fields,
            previous = null,
            documentTypes = DocumentTypeCatalog.builtIn,
        )

    private companion object {
        /** Every day of a leap year as the day the household loads. */
        val runDays: List<CalendarDay> = (0 until 366).map { CalendarDay(2028, 1, 1).addingDays(it) }
    }
}
