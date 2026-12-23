package com.ar.dosarcusina.app.security.codes

import com.ar.dosarcusina.archive.v3.CustomFact
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.core.values.KeptList
import com.ar.dosarcusina.core.values.MachineText
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.ManyLink
import com.ar.dosarcusina.store.Table
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.schema.withKeptFacts
import com.ar.dosarcusina.store.schema.withKeptValues
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/** The binder's codes are its sections' secret values and secret rows, whatever form they are sealed in. */
class BinderCodesTest {
    private val first = SealedText.PREFIX + "AAAA"
    private val second = SealedText.V2_PREFIX + "BBBB"

    @Test
    fun `codes of the first form alone need no keys kept before`() {
        val binder = binderOf(section(value = first), section(fact = first))
        assertEquals(listOf(first, first), BinderCodes.sealed(binder).toList())
        assertFalse(BinderCodes.holdsSealedToAPair(binder))
    }

    @Test
    fun `a code sealed to a pair, in a value or a row, needs its keys`() {
        assertTrue(BinderCodes.holdsSealedToAPair(binderOf(section(value = first), section(value = second))))
        assertTrue(BinderCodes.holdsSealedToAPair(binderOf(section(fact = second))))
        assertTrue(BinderCodes.holdsSealedToAPair(binderOf(section(fact = SealedText.FORM_START + "3:CCCC"))))
        assertFalse(BinderCodes.holdsSealedToAPair(binderOf(section(value = "0000"), section(fact = "sealed:v:x"))))
    }

    @Test
    fun `codes count wherever a section keeps them, in parts this build doesn't read and text that isn't JSON`() {
        val later = Asset(
            name = "Exemplu",
            templateKey = "other",
            valuesData = """{"later":{"type":"fromALaterBuild","inside":["$first"]}}""",
        )
        assertTrue(BinderCodes.holdsFormBefore(binderOf(later)))
        assertFalse(BinderCodes.holdsSealedToAPair(binderOf(later)))
        val unread = Asset(name = "Exemplu", templateKey = "other", customFactsData = "[{ $second, $first")
        assertTrue(BinderCodes.holdsFormBefore(binderOf(unread)))
        assertTrue(BinderCodes.holdsSealedToAPair(binderOf(unread)))
        assertFalse(BinderCodes.holdsFormBefore(binderOf(section(value = second), section(fact = "0000"))))
    }

    @Test
    fun `a code is sealed again at any depth, and what holds none stays the same instance`() {
        val stored = json("""{"pin":"$first","later":{"rows":[{"code":"$first"}]},"n":1}""")
        val again = BinderCodes.resealing(stored) { if (it == first) second else null }
        assertEquals(
            json("""{"pin":"$second","later":{"rows":[{"code":"$second"}]},"n":1}"""),
            again,
        )
        assertSame(stored, BinderCodes.resealing(stored) { null })
        val plain = json("""{"name":"VW Golf 2018","rows":["0000"]}""")
        assertSame(plain, BinderCodes.resealing(plain) { second })
    }

    private fun json(text: String) = checkNotNull(MachineText.parseOrNull(text))

    private fun section(value: String? = null, fact: String? = null): Asset {
        val plain = Asset(name = "Exemplu", templateKey = "other")
        val withValue = value?.let {
            plain.withKeptValues(plain.keptValues.replacingValue(FieldValues(mapOf("pin" to FieldValue.Text(it)))))
        } ?: plain
        return fact?.let {
            val row = CustomFact(UUID.randomUUID(), "Cod alarmă", it, isSecret = true)
            withValue.withKeptFacts(KeptList.made(listOf(row), CustomFact.codec, CustomFact::id))
        } ?: withValue
    }

    private fun binderOf(vararg assets: Asset): BinderView = object : BinderView {
        @Suppress("UNCHECKED_CAST")
        override fun <R : Any> all(table: Table<R>): List<R> =
            if (table == Tables.assets) assets.toList() as List<R> else emptyList()

        override fun <R : Any> row(table: Table<R>, row: Long): R? = null

        override fun linked(link: ManyLink, owner: Long): List<Long> = emptyList()

        override fun linkedTo(link: ManyLink, row: Long): List<Long> = emptyList()
    }
}
