package com.fxxkmoondrop.secret

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class MoondropSppReceiveTest {
    @Test fun `incomplete transport data is never returned as a shorter payload`() {
        for (size in listOf(1, 39, 260)) {
            val payload = ByteArray(size) { (it + 1).toByte() }
            val frame = MoondropSpp.frame(byteArrayOf(0, 0x1d, 0x0b, 5) + payload)
            for (checksummed in listOf(false, true)) {
                val wire = if (checksummed) (frame + byteArrayOf(0)).also {
                    it[2] = (it[2].toInt() or 1).toByte()
                } else frame
                for (end in 0 until wire.size) {
                    val partial = wire.copyOf(end)
                    assertNull("size=$size checksum=$checksummed end=$end", MoondropSpp.extractData(partial))
                    val buffer = ByteArrayOutputStream().apply { write(partial) }
                    assertNull(MoondropSpp.nextFrameFrom(buffer))
                    buffer.write(wire, end, wire.size - end)
                    val complete = MoondropSpp.nextFrameFrom(buffer)
                    assertArrayEquals(wire, complete)
                    assertArrayEquals(payload, MoondropSpp.extractData(complete!!))
                }
            }
        }
    }

    @Test fun `empty framed acknowledgements and short bare replies keep their payloads`() {
        assertArrayEquals(byteArrayOf(), MoondropSpp.extractData(
            MoondropSpp.frame(byteArrayOf(0, 0x1d, 0x0b, 6))))
        assertArrayEquals(byteArrayOf(63), MoondropSpp.extractData(byteArrayOf(0, 0x1d, 0x0b, 2, 63)))
    }

    @Test fun `preset lists must contain every declared id`() {
        assertNull(MoondropSpp.parsePresetIds(byteArrayOf()))
        assertNull(MoondropSpp.parsePresetIds(byteArrayOf(0)))
        val payload = byteArrayOf(6, 0, 1, 2, 3, 4, 63)
        for (end in 1 until payload.size) {
            assertNull("end=$end", MoondropSpp.parsePresetIds(payload.copyOf(end)))
        }
        assertArrayEquals(intArrayOf(0, 1, 2, 3, 4, 63), MoondropSpp.parsePresetIds(payload))
        assertArrayEquals(intArrayOf(63), MoondropSpp.parsePresetIds(byteArrayOf(1, 63)))
    }
}
