package com.ar.dosarcusina.ui.add

import com.ar.dosarcusina.app.share.InboxItem
import com.ar.dosarcusina.app.share.InboxNotice
import com.ar.dosarcusina.app.share.InboxNoticeCenter
import com.ar.dosarcusina.app.share.InboxPreview
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.locks.LockedWording
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * De verificat's rows: an item of a locked category says only „Document protejat”, one not read yet
 * names nothing while a lock is closed, and a file's name is said as a person would say it. Then the
 * share's notice: posted only with the person's leave, withdrawn once nothing it announced waits.
 */
class InboxWordingTest {
    private val zone = ZoneId.of("Europe/Bucharest")
    private val now = Instant.parse("2026-11-02T10:15:00Z")

    private fun item(
        name: String?,
        payload: InboxItem.Payload = InboxItem.Payload.PDF,
        files: Int = 1,
        at: Instant = now,
    ) = InboxItem(
        id = UUID.randomUUID(),
        receivedAt = at,
        payload = payload,
        files = List(files) { "file-${it + 1}.pdf" },
        sentName = name,
    )

    private val bill = InboxPreview(
        kind = "utilityInvoice",
        title = "Factură ENGIE Romania S.A.",
        categoryKey = "subscriptions",
        pageCount = 2,
        hasThumbnail = true,
    )

    private fun row(
        item: InboxItem,
        preview: InboxPreview?,
        locked: Set<String> = emptySet(),
        unlocked: Boolean = false,
    ) = InboxWording.row(item, preview, locked, isSessionUnlocked = unlocked, now = now, zone = zone)

    @Test
    fun `an item of a locked category shows only that it is locked`() {
        val shared = item("Factura ENGIE oct.pdf")
        val row = row(shared, bill, setOf("subscriptions"))
        assertEquals(LockedWording.document, row.title)
        assertEquals("Document protejat", row.title)
        assertEquals(DSSymbol.LOCK, row.symbol)
        assertFalse(row.showsThumbnail)
        assertTrue(row.isProtected)
        for (named in listOf("ENGIE", "Factur", "oct")) assertFalse(named in row.detail, "the row says „$named”")
    }

    @Test
    fun `opened, the lock shows what it is`() {
        val shared = item("Factura ENGIE oct.pdf")
        val row = row(shared, bill, setOf("subscriptions"), unlocked = true)
        assertEquals("Factură ENGIE Romania S.A.", row.title)
        assertTrue(row.showsThumbnail)
        assertFalse(row.isProtected)
    }

    @Test
    fun `not read yet while a lock is closed, it names nothing`() {
        val shared = item("Pasaport B-123-ABC.pdf")
        val row = row(shared, preview = null, locked = setOf("documents"))
        assertEquals("Un PDF", row.title)
        assertFalse("B-123-ABC" in row.detail)
        assertFalse(row.showsThumbnail)
    }

    @Test
    fun `a file's name is said as a person would say it, and a camera's name not at all`() {
        assertEquals("factura engie oct", InboxWording.cleanedName("factura_engie__oct (1).pdf"))
        assertEquals("Contract chirie", InboxWording.cleanedName("Contract chirie copy.PDF"))
        assertNull(InboxWording.cleanedName("IMG_2041.jpg"))
        assertNull(InboxWording.cleanedName("WhatsApp Image 2026-11-02 at 10.15.32.jpeg"))
        assertNull(InboxWording.cleanedName("document (1).pdf"))
        assertNull(InboxWording.cleanedName("Scan 2 nov. 2026.pdf"))
        assertEquals("WhatsApp", InboxWording.sender("IMG-20261102-WA0001.jpg"))
    }

    @Test
    fun `without a reading, the row says what it is made of and when it came`() {
        val photos = item("IMG-20261102-WA0001.jpg", InboxItem.Payload.IMAGES, files = 3)
        val row = row(photos, preview = null)
        assertEquals("Poze din WhatsApp", row.title)
        assertEquals("3 pagini · Primit azi la 12:15", row.detail)

        val yesterday = item("Contract chirie.pdf", at = now.minusSeconds(24 * 3600))
        assertEquals(
            "Primit ieri la 12:15",
            row(yesterday, null, unlocked = true).detail,
        )
    }

    @Test
    fun `a reading's title comes first, with where it came from unless it says the same`() {
        val shared = item("Factura ENGIE oct.pdf")
        val row = row(shared, bill)
        assertEquals("Factură ENGIE Romania S.A.", row.title)
        assertEquals("Factura ENGIE oct · 2 pagini · Primit azi la 12:15", row.detail)
    }

    @Test
    fun `the notice is posted only with the person's leave, and withdrawn once nothing it announced waits`() {
        val center = FakeCenter(allowed = true)
        val waiting = listOf(item("Factura.pdf"), item("Contract.pdf"))
        assertTrue(InboxNotice.announce(waiting, center, notificationsOn = true))
        assertEquals("Am primit 2 acte", center.shown?.title)

        // One of them filed: the other still waits, so it stays.
        assertFalse(InboxNotice.follow(setOf(waiting[1].id), notificationsOn = true, center))
        assertTrue(center.shown != null)
        // Can't tell what waits just now: it stays.
        assertFalse(InboxNotice.follow(null, notificationsOn = true, center))
        // Both gone: it goes.
        assertTrue(InboxNotice.follow(emptySet(), notificationsOn = true, center))
        assertNull(center.shown)

        assertFalse(InboxNotice.announce(waiting, FakeCenter(allowed = false), notificationsOn = true))
        assertFalse(InboxNotice.announce(waiting, center, notificationsOn = false))
        assertNull(center.shown)

        InboxNotice.announce(waiting, center, notificationsOn = true)
        assertTrue(InboxNotice.follow(waiting.map { it.id }.toSet(), notificationsOn = false, center))
    }

    private class FakeCenter(private val allowed: Boolean) : InboxNoticeCenter {
        var shown: InboxNotice.Content? = null

        override fun isAllowed() = allowed

        override fun post(content: InboxNotice.Content): Boolean {
            shown = content
            return true
        }

        override fun announced(): List<UUID>? = shown?.itemIds

        override fun withdraw() {
            shown = null
        }
    }
}
