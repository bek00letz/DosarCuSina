package com.ar.dosarcusina.core.wording

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** A size reads as the iPhone writes it: counted in 1 024s, at most one decimal, none when whole. */
class ByteWordingTest {
    @Test
    fun `the limits read as the iPhone says them`() {
        assertEquals("1 MB", ByteWording.memory(1L shl 20))
        assertEquals("128 MB", ByteWording.memory(128L shl 20))
        assertEquals("40 MB", ByteWording.memory(40L shl 20))
    }

    @Test
    fun `a size takes the largest unit it reaches, with one decimal at most and none when whole`() {
        assertEquals("1 KB", ByteWording.memory(1024))
        assertEquals("1,5 MB", ByteWording.memory(3L shl 19))
        assertEquals("1 GB", ByteWording.memory(1L shl 30))
    }
}
