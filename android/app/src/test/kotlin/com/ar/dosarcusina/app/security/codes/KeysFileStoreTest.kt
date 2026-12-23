package com.ar.dosarcusina.app.security.codes

import com.ar.dosarcusina.core.values.MachineText
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.security.SecureRandom

/**
 * `keys.json`: a write never leaves nothing that reads, `.previous` stands in only when `keys.json` doesn't
 * read, and a file that can't be read is set aside and kept, never written over or replaced.
 */
class KeysFileStoreTest {
    @TempDir
    lateinit var folder: File

    private val random = SecureRandom()
    private val store by lazy { KeysFileStore(folder) {} }

    @Test
    fun `no keys kept reads as none`() {
        assertEquals(KeysFileStore.Read.None, store.read())
    }

    @Test
    fun `the keys read back as written, and the ones before stay as previous`() {
        val first = keys("first")
        val second = keys("second")
        store.write(first)
        store.write(second)
        val read = store.read() as KeysFileStore.Read.Found
        assertEquals(second.phoneKey, read.keys.phoneKey)
        assertEquals(second.current.id, read.keys.current.id)
        assertArrayEquals(second.current.point, read.keys.current.point)
        assertEquals(FEW_ROUNDS, read.keys.current.recovery.iterations)
        assertTrue(File(folder, "keys.json.previous").exists())
        assertEquals(setOf("first", "second"), store.namedAliases())
    }

    @Test
    fun `keys json that doesn't read is set aside and previous reads in its place`() {
        store.write(keys("first"))
        store.write(keys("second"))
        File(folder, "keys.json").writeText("{ not keys")
        val read = store.read() as KeysFileStore.Read.Found
        assertEquals("first", read.keys.phoneKey.alias)
        val setAside = unread()
        assertEquals(1, setAside.size)
        assertEquals("{ not keys", setAside.single().readText())
        assertNull(store.namedAliases())
    }

    @Test
    fun `keys that were kept and don't read are unreadable, never none`() {
        folder.mkdirs()
        File(folder, "keys.json").writeText("[]")
        assertEquals(KeysFileStore.Read.Unreadable, store.read())
        assertEquals(KeysFileStore.Read.Unreadable, store.read())
        assertEquals(1, unread().size)
    }

    @Test
    fun `keys the phone doesn't give just now stay where they are and aren't written over`() {
        store.write(keys("first"))
        val main = File(folder, "keys.json")
        val before = main.readText()
        assertTrue(main.setReadable(false))
        try {
            assertEquals(KeysFileStore.Read.NotNow, store.read())
            assertThrows(IOException::class.java) { store.write(keys("second")) }
            assertNull(store.namedAliases())
        } finally {
            main.setReadable(true)
        }
        assertEquals(before, main.readText())
        assertTrue(unread().isEmpty())
        assertEquals("first", (store.read() as KeysFileStore.Read.Found).keys.phoneKey.alias)
    }

    @Test
    fun `keys a later build wrote stay as they are and aren't written over`() {
        folder.mkdirs()
        File(folder, "keys.json").writeText("""{"format":2,"what":"later"}""")
        assertEquals(KeysFileStore.Read.Newer, store.read())
        assertThrows(IOException::class.java) { store.write(keys("first")) }
        assertNull(store.namedAliases())
        assertEquals("""{"format":2,"what":"later"}""", File(folder, "keys.json").readText())
        assertTrue(unread().isEmpty())
    }

    @Test
    fun `a file that isn't keys and can't be set aside isn't written over`() {
        folder.mkdirs()
        File(folder, "keys.json").writeText("not keys")
        assertTrue(folder.setWritable(false))
        try {
            assertThrows(IOException::class.java) { store.write(keys("first")) }
        } finally {
            folder.setWritable(true)
        }
        assertEquals("not keys", File(folder, "keys.json").readText())
    }

    @Test
    fun `a write never turns a file that doesn't read into previous`() {
        store.write(keys("first"))
        File(folder, "keys.json.previous").writeText("not keys")
        store.write(keys("second"))
        assertEquals(listOf("not keys"), unread().map { it.readText() })
        assertEquals("second", (store.read() as KeysFileStore.Read.Found).keys.phoneKey.alias)
        val previous = checkNotNull(MachineText.parseOrNull(File(folder, "keys.json.previous").readText()))
        assertEquals("first", CodeKeys.read(previous)?.phoneKey?.alias)
    }

    @Test
    fun `a pair whose id isn't its public half's doesn't read`() {
        val kept = keys("phone")
        val other = keys("other").current
        val mixed = CodeKeys(kept.phoneKey, listOf(KeptPair(other.id, kept.current.point, other.recovery, null, false)))
        assertNull(CodeKeys.read(mixed.toJson()))
        assertEquals(kept.current.id, CodeKeys.read(kept.toJson())?.current?.id)
    }

    private fun unread(): List<File> =
        folder.listFiles { file -> file.name.startsWith("keys.json.unread-") }.orEmpty().toList()

    private fun keys(alias: String): CodeKeys = CodeSealing.newPair(random).use { pair ->
        val code = RecoveryCode.random(random)
        val recovery = RecoveryBox.seal(pair.scalar, code, pair.id, random, FEW_ROUNDS)
        val wrapped = WrappedHalf(byteArrayOf(1), byteArrayOf(2), byteArrayOf(3))
        val kept = KeptPair(pair.id, pair.point, recovery, wrapped, codeSeen = false)
        CodeKeys(PhoneKeyInfo(alias, PhoneKeyKind.UNLOCK, SIZE), listOf(kept))
    }

    private companion object {
        const val FEW_ROUNDS = 1000
        const val SIZE = 2048
    }
}
