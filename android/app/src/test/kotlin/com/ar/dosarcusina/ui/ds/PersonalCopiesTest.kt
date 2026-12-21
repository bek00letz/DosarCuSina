package com.ar.dosarcusina.ui.ds

import com.ar.dosarcusina.core.values.MachineText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * A personal copy is taken off the clipboard only while it is still the app's own, when the person
 * comes back to the app or after a minute in front, and the app keeps nothing of the value meanwhile.
 */
class PersonalCopiesTest {
    private class MemoryStore : PendingCopyStore {
        var kept: PendingCopy? = null
        override fun read(): PendingCopy? = kept
        override fun write(copy: PendingCopy) {
            kept = copy
        }
        override fun forget() {
            kept = null
        }
    }

    /** A clipboard another app can write to; [readable] false is the app away from the front. */
    private class FakeClipboard : PersonalClipboard {
        var held: String? = null
        var heldStamp: Long? = null
        var readable = true
        var textReads = 0
        private var nextStamp = 1_000L

        fun put(text: String) {
            held = text
            heldStamp = nextStamp++
        }

        override fun stamp(): Long? = if (readable) heldStamp else null
        override fun text(): String? {
            if (!readable) return null
            textReads += 1
            return held
        }
        override fun clear() {
            held = null
            heldStamp = null
        }
    }

    /** A keyed digest, as the Keystore's: the same text gives the same digest only under its key. */
    private class KeyedDigester(key: String = "test-key") : PersonalCopyDigester {
        private val spec = SecretKeySpec(key.toByteArray(), "HmacSHA256")
        override fun digest(text: String): String {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(spec)
            return MachineText.hex(mac.doFinal(text.toByteArray(Charsets.UTF_8)))
        }
    }

    private var now = 5_000L
    private val store = MemoryStore()
    private val clipboard = FakeClipboard()
    private val copies = PersonalCopies(store, clipboard, KeyedDigester(), clock = { now })

    private fun copy(text: String) {
        clipboard.put(text)
        copies.copied(text)
    }

    @Test
    fun `the copy is cleared when the person comes back and the clipboard still holds it`() {
        copy(CNP)
        clipboard.readable = false
        now += 5 * 60_000L
        clipboard.readable = true
        assertEquals(PersonalCopies.Outcome.CLEARED, copies.check(PersonalCopies.Moment.RETURNED))
        assertNull(clipboard.held)
        assertNull(store.kept)
    }

    @Test
    fun `coming back clears it at once, before the minute`() {
        copy(CNP)
        now += 2_000L
        assertEquals(PersonalCopies.Outcome.CLEARED, copies.check(PersonalCopies.Moment.RETURNED))
    }

    @Test
    fun `something copied since by anyone else is left on the clipboard and the copy forgotten`() {
        copy(CNP)
        clipboard.put("Text copiat din altă aplicație")
        val readsBefore = clipboard.textReads
        assertEquals(PersonalCopies.Outcome.REPLACED, copies.check(PersonalCopies.Moment.RETURNED))
        assertEquals("Text copiat din altă aplicație", clipboard.held)
        assertNull(store.kept)
        // Another stamp already tells it apart: what someone else copied is never read.
        assertEquals(readsBefore, clipboard.textReads)
    }

    @Test
    fun `the same stamp with other text is not the copy`() {
        copy(CNP)
        clipboard.held = "1234"
        assertEquals(PersonalCopies.Outcome.REPLACED, copies.check(PersonalCopies.Moment.RETURNED))
        assertEquals("1234", clipboard.held)
    }

    @Test
    fun `without a stamp the digest alone decides`() {
        clipboard.readable = false
        clipboard.put(CNP)
        copies.copied(CNP)
        assertNull(store.kept?.clipStamp)
        clipboard.readable = true
        assertEquals(PersonalCopies.Outcome.CLEARED, copies.check(PersonalCopies.Moment.RETURNED))

        clipboard.readable = false
        clipboard.put(DOCUMENT_NUMBER)
        copies.copied(DOCUMENT_NUMBER)
        clipboard.readable = true
        clipboard.put("altceva")
        assertEquals(PersonalCopies.Outcome.REPLACED, copies.check(PersonalCopies.Moment.RETURNED))
        assertEquals("altceva", clipboard.held)
    }

    @Test
    fun `while the clipboard can't be read the copy keeps waiting`() {
        copy(CNP)
        clipboard.readable = false
        assertEquals(PersonalCopies.Outcome.UNREADABLE, copies.check(PersonalCopies.Moment.RETURNED))
        assertNotNull(store.kept)
        assertEquals(CNP, clipboard.held)
        clipboard.readable = true
        assertEquals(PersonalCopies.Outcome.CLEARED, copies.check(PersonalCopies.Moment.RETURNED))
    }

    @Test
    fun `in front the copy stays for a minute, then goes`() {
        copy(CNP)
        now += PersonalCopies.LIFETIME_MILLIS - 1
        assertEquals(PersonalCopies.Outcome.NOT_YET, copies.check(PersonalCopies.Moment.IN_FRONT))
        assertEquals(CNP, clipboard.held)
        now += 1
        assertEquals(PersonalCopies.Outcome.CLEARED, copies.check(PersonalCopies.Moment.IN_FRONT))
        assertNull(clipboard.held)
    }

    @Test
    fun `a clock that went back counts as due`() {
        copy(CNP)
        now -= 10_000L
        assertTrue(copies.isDue(store.kept!!, PersonalCopies.Moment.IN_FRONT))
    }

    @Test
    fun `a newer copy replaces the one waiting`() {
        copy(CNP)
        copy(DOCUMENT_NUMBER)
        assertEquals(PersonalCopies.Outcome.CLEARED, copies.check(PersonalCopies.Moment.RETURNED))
        assertEquals(PersonalCopies.Outcome.NOTHING_WAITING, copies.check(PersonalCopies.Moment.RETURNED))
    }

    @Test
    fun `nothing of the value is kept, not even its plain digest`() {
        copy(PIN)
        val kept = store.kept!!.toString()
        assertFalse(kept.contains(PIN))
        val plain = MachineText.hex(MessageDigest.getInstance("SHA-256").digest(PIN.toByteArray()))
        assertFalse(kept.contains(plain))
        // The digest is the key's: another key never matches it.
        assertNotEquals(store.kept!!.digest, KeyedDigester("another-key").digest(PIN))
    }

    @Test
    fun `a copy whose digest can't be made is not remembered`() {
        store.kept = PendingCopy(digest = "ab", copiedAt = 0L, clipStamp = null)
        val failing = PersonalCopies(store, clipboard, { null }, clock = { now })
        clipboard.put(CNP)
        failing.copied(CNP)
        assertNull(store.kept)
        assertEquals(PersonalCopies.Outcome.NOTHING_WAITING, failing.check(PersonalCopies.Moment.RETURNED))
        assertEquals(CNP, clipboard.held)
    }

    private companion object {
        const val CNP = "1800101990006"
        const val DOCUMENT_NUMBER = "RX 123456"
        const val PIN = "0000"
    }
}
