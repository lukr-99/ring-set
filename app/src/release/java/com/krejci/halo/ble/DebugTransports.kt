@file:Suppress("UNUSED_PARAMETER")

package com.krejci.halo.ble

import android.content.Context
import android.content.Intent

/**
 * Release build stub: the app always uses real BLE. The debug build's version of this object
 * adds the fake ring and the PC bridge (see docs/ring-bridge.md).
 */
object DebugTransports {
    const val AVAILABLE = false

    const val BLE = "ble"
    val MODES = listOf(BLE)

    fun mode(context: Context): String = BLE
    fun setMode(context: Context, mode: String) {}
    fun applyLaunchExtras(context: Context, intent: Intent?) {}
    fun describe(context: Context): String = "Phone Bluetooth"
    fun create(context: Context): RingTransport? = null
}
