package com.mindinventory.autobot.service

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Converts an RGBA_8888 plane, whose rows may be padded to [rowStride] bytes, to 0xAARRGGBB pixels.
 * The last row does not need its padding.
 */
fun rgbaToArgb(source: ByteBuffer, width: Int, height: Int, rowStride: Int, pixelStride: Int): IntArray {
    require(pixelStride == 4 && rowStride >= width * pixelStride) { "Unsupported layout $pixelStride/$rowStride" }
    val buffer = source.duplicate().order(ByteOrder.BIG_ENDIAN)
    val out = IntArray(width * height)
    for (y in 0 until height) {
        buffer.position(y * rowStride)
        buffer.asIntBuffer().get(out, y * width, width)
    }
    // Read big endian each value is 0xRRGGBBAA; rotate alpha to the front.
    for (i in out.indices) out[i] = Integer.rotateRight(out[i], 8)
    return out
}
