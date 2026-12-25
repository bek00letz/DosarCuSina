package com.ar.dosarcusina.app.drafts

import com.ar.dosarcusina.core.text.PaymentCardNumbers
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.JsonCodec
import com.ar.dosarcusina.core.values.MachineText
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import java.math.BigDecimal
import java.time.Instant

/**
 * One object of a draft's JSON, read a value at a time: one that isn't there, or that an older or newer
 * version of the form wrote as something else, reads as none, so the form fills in its own default and the
 * rest of the draft still opens.
 */
@Suppress("TooManyFunctions") // One reader for each kind of value a draft holds.
class DraftReader(json: JsonElement?) {
    private val fields: JsonObject = json as? JsonObject ?: JsonObject(emptyMap())

    private fun primitive(key: String): JsonPrimitive? = (fields[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }

    fun text(key: String): String? = primitive(key)?.takeIf { it.isString }?.contentOrNull

    fun flag(key: String): Boolean = flagOrNull(key) ?: false

    /** A choice the form keeps only when it differs from what was suggested. */
    fun flagOrNull(key: String): Boolean? = primitive(key)?.booleanOrNull

    fun int(key: String): Int? = primitive(key)?.intOrNull

    fun number(key: String): Double? = primitive(key)?.doubleOrNull

    /** An amount, kept as its decimal text. */
    fun decimal(key: String): BigDecimal? = text(key)?.toBigDecimalOrNull()

    fun day(key: String): CalendarDay? = text(key)?.let { CalendarDay.parse(it) }

    fun moment(key: String): Instant? = text(key)?.let { MachineText.moment(it) }

    fun texts(key: String): List<String> =
        (fields[key] as? JsonArray).orEmpty().mapNotNull { entry ->
            (entry as? JsonPrimitive)?.takeIf { it.isString }?.content
        }

    /** The objects of a list, each read as this one is. */
    fun objects(key: String): List<DraftReader> =
        (fields[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().map(::DraftReader)

    /** The objects of an object, by key, each read as this one is. */
    fun children(key: String): Map<String, DraftReader> =
        (fields[key] as? JsonObject).orEmpty().mapNotNull { (name, entry) ->
            (entry as? JsonObject)?.let { name to DraftReader(it) }
        }.toMap()

    /** An object inside this one; none when it isn't there. */
    fun child(key: String): DraftReader? = (fields[key] as? JsonObject)?.let(::DraftReader)

    fun <T> value(key: String, codec: JsonCodec<T>): T? = fields[key]?.takeIf { it !is JsonNull }?.let(codec::decode)
}

/** A form's value as its draft writes it, from the two functions that write and read its object. */
class DraftCodec<T>(private val write: (T) -> JsonElement, private val read: (DraftReader) -> T?) : JsonCodec<T> {
    override fun decode(json: JsonElement): T? = (json as? JsonObject)?.let { read(DraftReader(it)) }

    override fun encode(value: T): JsonElement = write(value)
}

/** [text] as a draft keeps it: a card number in it masked, as any save masks it. */
fun draftWords(text: String): String = PaymentCardNumbers.redact(text)
