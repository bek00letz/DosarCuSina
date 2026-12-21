package com.ar.dosarcusina.core.values

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID

/**
 * An id worked out from a name, as the iOS app's `NameBasedID`
 * (ios/DosarCuSina/Services/Persistence/NameBasedID.swift): the same space and parts give the same id
 * on every device and on both apps, so what two devices make by the same rule is one record (copies
 * that meet are joined). A name-based UUID in version 5's layout, from SHA-256. A capture lesson's id
 * and the extinguisher a repair adds to a car (`KitAndExtinguisherStep`) are made this way.
 */
object NameBasedId {
    private const val SEPARATOR = "\u001F"
    private const val UUID_BYTE_COUNT = 16
    private const val VERSION_INDEX = 6
    private const val VARIANT_INDEX = 8
    private const val VERSION_CLEAR = 0x0F
    private const val VERSION_FIVE = 0x50
    private const val VARIANT_CLEAR = 0x3F
    private const val VARIANT_RFC4122 = 0x80

    /** The id of [parts] within [space], each joined by the unit separator. */
    fun make(space: String, parts: List<String>): UUID {
        val name = (listOf(space) + parts).joinToString(SEPARATOR)
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(name.toByteArray(Charsets.UTF_8))
            .copyOf(UUID_BYTE_COUNT)
        hash[VERSION_INDEX] = ((hash[VERSION_INDEX].toInt() and VERSION_CLEAR) or VERSION_FIVE).toByte()
        hash[VARIANT_INDEX] = ((hash[VARIANT_INDEX].toInt() and VARIANT_CLEAR) or VARIANT_RFC4122).toByte()
        val buffer = ByteBuffer.wrap(hash)
        return UUID(buffer.getLong(), buffer.getLong())
    }
}
