package com.krejci.halo.ble

import android.content.Context
import android.content.Intent
import android.util.Log
import com.krejci.halo.ble.debug.BridgeFrames
import com.krejci.halo.ble.debug.FakeRingTransport
import com.krejci.halo.ble.debug.TcpBridgeTransport

/**
 * Debug build: picks the ring link. The release build has a stub with the same API that always
 * uses real BLE, so none of this code ships.
 *
 * Choose the link in the Ring tab ("Developer: ring link") or with launch extras, which is what
 * adb and Maestro use:
 *
 *     adb shell am start -S -n com.krejci.halo/.MainActivity --es ring_transport fake
 *     adb shell am start -S -n com.krejci.halo/.MainActivity --es ring_transport bridge \
 *         --es bridge_host 10.0.2.2 --ei bridge_port 7880
 *
 * The choice is saved, so later launches keep it. `--es ring_transport ble` goes back to BLE.
 */
object DebugTransports {
    const val AVAILABLE = true

    const val BLE = "ble"
    const val FAKE = "fake"
    const val BRIDGE = "bridge"
    val MODES = listOf(BLE, FAKE, BRIDGE)

    const val EXTRA_TRANSPORT = "ring_transport"
    const val EXTRA_HOST = "bridge_host"
    const val EXTRA_PORT = "bridge_port"

    /** 10.0.2.2 is the host PC as seen from the Android emulator. */
    const val DEFAULT_HOST = "10.0.2.2"

    private const val PREFS = "halo_debug"
    private const val TAG = "RingTransport"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun mode(context: Context): String = prefs(context).getString(EXTRA_TRANSPORT, BLE).takeIf { it in MODES } ?: BLE
    fun host(context: Context): String = prefs(context).getString(EXTRA_HOST, null) ?: DEFAULT_HOST
    fun port(context: Context): Int = prefs(context).getInt(EXTRA_PORT, BridgeFrames.DEFAULT_PORT)

    fun setMode(context: Context, mode: String) {
        require(mode in MODES) { "unknown ring transport: $mode" }
        prefs(context).edit().putString(EXTRA_TRANSPORT, mode).apply()
    }

    /** Save the link from launch extras, if any. Call before the ViewModel is created. */
    fun applyLaunchExtras(context: Context, intent: Intent?) {
        val i = intent ?: return
        val e = prefs(context).edit()
        i.getStringExtra(EXTRA_TRANSPORT)?.lowercase()?.let { m ->
            if (m in MODES) e.putString(EXTRA_TRANSPORT, m) else Log.w(TAG, "Ignoring unknown $EXTRA_TRANSPORT=$m")
        }
        i.getStringExtra(EXTRA_HOST)?.takeIf { it.isNotBlank() }?.let { e.putString(EXTRA_HOST, it.trim()) }
        if (i.hasExtra(EXTRA_PORT)) {
            val p = i.getIntExtra(EXTRA_PORT, -1).takeIf { it > 0 } ?: i.getStringExtra(EXTRA_PORT)?.toIntOrNull()
            if (p != null && p in 1..65535) e.putInt(EXTRA_PORT, p)
        }
        e.apply()
    }

    /** Short text for the UI, for example "PC bridge 10.0.2.2:7880". */
    fun describe(context: Context): String = when (mode(context)) {
        FAKE -> "Fake ring (simulated, no hardware)"
        BRIDGE -> "PC bridge ${host(context)}:${port(context)}"
        else -> "Phone Bluetooth"
    }

    /** The link to use, or null for the default real BLE link. */
    fun create(context: Context): RingTransport? {
        val t = when (mode(context)) {
            FAKE -> FakeRingTransport(MainLooperScheduler())
            BRIDGE -> TcpBridgeTransport(host(context), port(context))
            else -> null
        }
        Log.i(TAG, "Ring link: ${describe(context)}")
        return t
    }
}
