package com.krejci.halo.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import java.util.UUID

/**
 * The real ring over Android BLE GATT. This is the code that used to live inside [RingBle]:
 * connect, discover both services, enable notifications one descriptor at a time, then report
 * ready. Caller must hold BLUETOOTH_CONNECT.
 */
class GattTransport(private val context: Context) : RingTransport {

    override val name = "ble"

    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var v2WriteChar: BluetoothGattCharacteristic? = null
    private val cccdQueue = ArrayDeque<BluetoothGattDescriptor>()
    @Volatile private var listener: RingTransport.Listener? = null

    companion object {
        val SVC: UUID = UUID.fromString("6e40fff0-b5a3-f393-e0a9-e50e24dcca9e")
        val WRITE_UUID: UUID = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
        val NOTIFY_UUID: UUID = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
        val SVC_V2: UUID = UUID.fromString("de5bf728-d711-4e47-af26-65e3012a5dc7")
        val CMD_V2_UUID: UUID = UUID.fromString("de5bf72a-d711-4e47-af26-65e3012a5dc7")
        val NOTIFY_V2_UUID: UUID = UUID.fromString("de5bf729-d711-4e47-af26-65e3012a5dc7")
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private fun adapter(): BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    override fun unavailableReason(): String? {
        val a = adapter()
        return if (a == null || !a.isEnabled) "Bluetooth is off" else null
    }

    @SuppressLint("MissingPermission")
    override fun connect(address: String, listener: RingTransport.Listener) {
        this.listener = listener
        val a = adapter() ?: throw IllegalStateException("No Bluetooth adapter")
        gatt = a.getRemoteDevice(address).connectGatt(context, false, cb, BluetoothDevice.TRANSPORT_LE)
    }

    @SuppressLint("MissingPermission")
    override fun disconnect() {
        try { gatt?.disconnect(); gatt?.close() } catch (_: Exception) {}
        gatt = null; writeChar = null; v2WriteChar = null
    }

    @SuppressLint("MissingPermission")
    override fun write(channel: RingTransport.Channel, packet: ByteArray) {
        val g = gatt ?: return
        when (channel) {
            RingTransport.Channel.COMMAND -> {
                val ch = writeChar ?: return
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) g.writeCharacteristic(ch, packet, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
                else { @Suppress("DEPRECATION") run { ch.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE; ch.value = packet; g.writeCharacteristic(ch) } }
            }
            RingTransport.Channel.BIG_DATA -> {
                val ch = v2WriteChar ?: return
                val noResp = (ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                val type = if (noResp) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) g.writeCharacteristic(ch, packet, type)
                else { @Suppress("DEPRECATION") run { ch.writeType = type; ch.value = packet; g.writeCharacteristic(ch) } }
            }
        }
    }

    private val cb = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(g: BluetoothGatt, s: Int, ns: Int) {
            when (ns) {
                BluetoothProfile.STATE_CONNECTED -> { listener?.onLinkUp(); g.discoverServices() }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    writeChar = null; v2WriteChar = null
                    listener?.onDisconnected()
                    if (gatt === g) gatt = null
                    try { g.close() } catch (_: Exception) {}
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(g: BluetoothGatt, s: Int) {
            val svc1 = g.getService(SVC)
            writeChar = svc1?.getCharacteristic(WRITE_UUID)
            val nc1 = svc1?.getCharacteristic(NOTIFY_UUID)
            if (writeChar == null || nc1 == null) {
                listener?.onSetupFailed("Ring service not found")
                return
            }
            cccdQueue.clear()
            g.setCharacteristicNotification(nc1, true)
            nc1.getDescriptor(CCCD)?.let { cccdQueue.addLast(it) }
            val svc2 = g.getService(SVC_V2)
            v2WriteChar = svc2?.getCharacteristic(CMD_V2_UUID)
            val nc2 = svc2?.getCharacteristic(NOTIFY_V2_UUID)
            if (nc2 != null) { g.setCharacteristicNotification(nc2, true); nc2.getDescriptor(CCCD)?.let { cccdQueue.addLast(it) } }
            writeNextCccd(g)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, s: Int) = writeNextCccd(g)
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, v: ByteArray) = route(ch.uuid, v.copyOf())
        @Deprecated("Deprecated in API 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) { route(ch.uuid, (ch.value ?: return).copyOf()) }
    }

    @SuppressLint("MissingPermission")
    private fun writeNextCccd(g: BluetoothGatt) {
        val d = cccdQueue.removeFirstOrNull()
        if (d == null) { listener?.onReady(v2WriteChar != null); return }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        else { @Suppress("DEPRECATION") run { d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; g.writeDescriptor(d) } }
    }

    private fun route(uuid: UUID, v: ByteArray) {
        val channel = if (uuid == NOTIFY_V2_UUID) RingTransport.Channel.BIG_DATA else RingTransport.Channel.COMMAND
        listener?.onPacket(channel, v)
    }
}
