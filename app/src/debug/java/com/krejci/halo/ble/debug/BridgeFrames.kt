package com.krejci.halo.ble.debug

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream

/**
 * Wire format between the app and tools/ring-bridge/bridge.py. Full spec: docs/ring-bridge.md.
 *
 * Every frame is `[type: u8][length: u16 big-endian][payload: length bytes]`.
 */
object BridgeFrames {
    // app -> bridge
    const val CONNECT = 0x01        // payload: ring address as UTF-8 (may be empty)
    const val DISCONNECT = 0x02     // payload: none
    const val WRITE = 0x03          // payload: [channel][packet bytes]

    // bridge -> app
    const val LINK_UP = 0x80        // payload: none. Ring link is up, notifications not ready yet.
    const val READY = 0x81          // payload: [hasBigData 0|1]
    const val DISCONNECTED = 0x82   // payload: reason as UTF-8
    const val NOTIFY = 0x83         // payload: [channel][packet bytes]
    const val ERROR = 0x84          // payload: reason as UTF-8. Link set-up failed.

    const val CH_COMMAND = 0x01
    const val CH_BIG_DATA = 0x02

    const val DEFAULT_PORT = 7880
    const val MAX_PAYLOAD = 0xFFFF

    class Frame(val type: Int, val payload: ByteArray)

    fun encode(type: Int, payload: ByteArray = ByteArray(0)): ByteArray {
        require(payload.size <= MAX_PAYLOAD) { "payload too big: ${payload.size}" }
        val out = ByteArray(3 + payload.size)
        out[0] = type.toByte()
        out[1] = (payload.size shr 8).toByte()
        out[2] = payload.size.toByte()
        System.arraycopy(payload, 0, out, 3, payload.size)
        return out
    }

    /** Read one frame, or null at a clean end of stream. Throws on a truncated frame. */
    fun read(input: InputStream): Frame? {
        val type = input.read()
        if (type < 0) return null
        val data = DataInputStream(input)
        val len = try { data.readUnsignedShort() } catch (e: EOFException) { throw EOFException("truncated frame header") }
        val payload = ByteArray(len)
        data.readFully(payload)
        return Frame(type, payload)
    }
}
