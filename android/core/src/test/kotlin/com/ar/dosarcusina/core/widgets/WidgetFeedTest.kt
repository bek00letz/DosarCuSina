package com.ar.dosarcusina.core.widgets

import com.ar.dosarcusina.core.urgency.AttentionUrgency
import com.ar.dosarcusina.core.urgency.Consequence
import com.ar.dosarcusina.core.urgency.DeadlineSnapshot
import com.ar.dosarcusina.core.urgency.ReminderProfile
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.ObligationStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

class WidgetFeedTest {
    private val today = CalendarDay(2026, 11, 10)
    private val openId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val lockedId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val inAppId = UUID.fromString("33333333-3333-3333-3333-333333333333")
    private val exampleId = UUID.fromString("44444444-4444-4444-4444-444444444444")
    private val profile = ReminderProfile(graceDays = 0, leadDays = listOf(14), consequence = Consequence.LEGAL)

    private fun sampleFeed(): WidgetFeed {
        val deadlines = listOf(
            DeadlineSnapshot(
                id = openId,
                status = ObligationStatus.ACTIVE,
                dueDay = today,
                reminders = profile,
                title = "RCA",
                sectionName = "VW Golf 2018",
                symbol = "car.fill",
                tint = "blue",
            ),
            DeadlineSnapshot(
                id = lockedId,
                status = ObligationStatus.ACTIVE,
                dueDay = today.addingDays(2),
                reminders = profile,
                isSensitive = true,
                title = "Buletin secret",
                sectionName = "Ion Popescu",
            ),
            DeadlineSnapshot(
                id = inAppId,
                status = ObligationStatus.ACTIVE,
                dueDay = today.addingDays(3),
                reminders = profile,
                closesInTheApp = true,
                title = "Pașaport",
                sectionName = "Ion Popescu",
            ),
            DeadlineSnapshot(
                id = exampleId,
                status = ObligationStatus.ACTIVE,
                dueDay = today,
                reminders = profile,
                isExample = true,
                title = "Exemplu RCA",
                sectionName = "Exemplu",
            ),
        )
        return WidgetFeed.build(deadlines, today, Instant.parse("2026-11-10T08:00:00Z"))
    }

    @Test
    fun `build excludes examples, masks sensitive rows, and round-trips through JSON`() {
        val feed = sampleFeed()
        assertEquals(1, feed.needsActionCount)
        assertEquals(listOf(openId, lockedId, inAppId), feed.items.map { it.obligationId })

        val decoded = WidgetFeed.decode(WidgetFeed.encode(feed))
        assertNotNull(decoded)
        assertEquals(feed, decoded)
    }

    @Test
    fun `WidgetContent filters completed rows and WidgetLayout selects family`() {
        val rows = WidgetContent.rows(sampleFeed(), completed = emptyList(), today = today, limit = 8)
        assertEquals(3, rows.size)
        assertTrue(rows[0].canComplete)
        assertEquals(AttentionUrgency.TODAY, rows[0].urgency)
        assertFalse(rows[1].canComplete)
        assertEquals("Termen protejat", rows[1].title)
        assertNull(rows[1].subtitle)
        assertFalse(rows[2].canComplete)

        val afterDone = WidgetContent.rows(
            sampleFeed(),
            completed = listOf(WidgetCompletion(openId, today)),
            today = today,
            limit = 8,
        )
        assertEquals(listOf(lockedId, inAppId), afterDone.map { it.id })
        assertEquals(WidgetLayout.Family.SMALL, WidgetLayout.familyForWidthDp(180))
        assertEquals(WidgetLayout.Family.MEDIUM, WidgetLayout.familyForWidthDp(260))
        assertEquals(1, WidgetLayout.rows(WidgetLayout.Family.SMALL))
        assertEquals(2, WidgetLayout.rows(WidgetLayout.Family.MEDIUM))
    }
}
