package com.mindinventory.autobot.service

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Test

class PixelConversionTest {
    @Test
    fun skipsRowPaddingAndMovesAlphaToTheFront() {
        fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
        // 2 x 2 RGBA with 4 bytes of padding after the first row and none after the last.
        val data = bytes(
            0x11, 0x22, 0x33, 0xFF, 0x44, 0x55, 0x66, 0xFF, 9, 9, 9, 9,
            0x77, 0x88, 0x99, 0xFF, 0xAA, 0xBB, 0xCC, 0x80,
        )
        val expected = intArrayOf(0xFF112233.toInt(), 0xFF445566.toInt(), 0xFF778899.toInt(), 0x80AABBCC.toInt())
        assertArrayEquals(expected, rgbaToArgb(ByteBuffer.wrap(data), 2, 2, 12, 4))
    }
}
