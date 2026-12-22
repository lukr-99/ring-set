package com.krejci.halo.ble

/**
 * Wraps a transport and rewrites what arrives from it, so a test can hand [RingBle] the odd or
 * broken packets a real ring might send.
 */
class TamperingTransport(
    private val inner: RingTransport,
    var tamper: (RingTransport.Channel, ByteArray) -> ByteArray = { _, data -> data },
) : RingTransport by inner {

    override fun connect(address: String, listener: RingTransport.Listener) {
        inner.connect(address, object : RingTransport.Listener by listener {
            override fun onPacket(channel: RingTransport.Channel, data: ByteArray) =
                listener.onPacket(channel, tamper(channel, data))
        })
    }
}
