package com.krejci.halo.ble

import org.junit.Assert.assertEquals
import org.junit.Test

class RingProtocolTest {

    @Test fun checksumWrapsModulo256() {
        // From docs/RING_PROTOCOL.md: 0x9e + 0xee wraps to 0x8c (modulo 255 would give 0x8d).
        val p = RingProtocol.packet(byteArrayOf(0x9e.toByte(), 0xee.toByte()))
        assertEquals(16, p.size)
        assertEquals(0x8c, p[15].toInt() and 0xFF)
    }

    @Test fun bcdRoundTrips() {
        for (v in 0..99) assertEquals(v, RingProtocol.bcd(RingProtocol.bcdEncode(v)))
    }

    @Test fun bcdReadsEveryByteWithoutThrowing() {
        for (i in 0..255) {
            val hi = i shr 4
            val lo = i and 0x0F
            val expected: Int? = if (hi <= 9 && lo <= 9) hi * 10 + lo else null
            assertEquals("byte $i", expected, RingProtocol.bcd(i.toByte()))
        }
    }

    @Test fun littleEndianReaders() {
        val b = byteArrayOf(0x34, 0x12, 0x78, 0x56)
        assertEquals(0x1234, RingProtocol.u16(b, 0))
        assertEquals(0x56781234L, RingProtocol.le32(b, 0))
    }
}
