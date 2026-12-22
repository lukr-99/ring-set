package com.krejci.halo.ble

import android.content.Context
import android.util.Log
import com.krejci.halo.data.MetricSample
import com.krejci.halo.data.MetricType
import com.krejci.halo.data.SleepSegment
import com.krejci.halo.data.SyncResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.ByteArrayOutputStream
import java.util.TreeMap

enum class Conn { DISCONNECTED, CONNECTING, CONNECTED }
data class IntervalInfo(val enabled: Boolean, val minutes: Int)
data class BatteryInfo(val level: Int, val charging: Boolean)
enum class ClockSyncState { NOT_CHECKED, CONNECTING, SETTING, CONFIRMED, FAILED }
data class ClockSyncInfo(
    val state: ClockSyncState = ClockSyncState.NOT_CHECKED,
    val confirmedAtMs: Long = 0L,
    val source: String = "",
)

/**
 * Talks to a Colmi R0x / QRing ring. All protocol logic lives here; the UI only observes the
 * StateFlows and calls the action methods. The bytes travel over a [RingTransport]: real BLE
 * ([GattTransport], the default) or, in debug builds, a fake ring or a TCP bridge to a PC.
 * With BLE the caller must hold BLUETOOTH_CONNECT.
 */
class RingBle(
    transport: RingTransport,
    mac: String,
    private val handler: RingScheduler = MainLooperScheduler(),
) {

    constructor(context: Context, mac: String) : this(GattTransport(context.applicationContext), mac)

    /** The link in use. Swap it with [useTransport]. */
    @Volatile var transport: RingTransport = transport
        private set

    private val _activeMac = MutableStateFlow(mac)
    /** The address of the ring in use. The UI collects it, so every header follows a switch. */
    val activeMac: StateFlow<String> = _activeMac
    val mac: String get() = _activeMac.value

    val conn = MutableStateFlow(Conn.DISCONNECTED)
    val status = MutableStateFlow("Ready")
    val battery = MutableStateFlow<BatteryInfo?>(null)
    val interval = MutableStateFlow<IntervalInfo?>(null)
    val clockSync = MutableStateFlow(ClockSyncInfo())
    val syncingState = MutableStateFlow(false)
    val syncStatus = MutableStateFlow("")
    /** Live heart rate (bpm) while a real-time session runs, else null. */
    val liveHr = MutableStateFlow<Int?>(null)
    /** Human-readable state of the live session ("Connecting…", "Measuring…", errors). */
    val liveStatus = MutableStateFlow("")
    /** True while the ring is in camera-shutter mode (a shake fires [onCameraShutter]). */
    val cameraMode = MutableStateFlow(false)
    /** Invoked (on the main thread) each time the ring signals a "take photo" gesture. */
    var onCameraShutter: (() -> Unit)? = null

    @Volatile private var hasBigData = false
    private var connecting = false
    @Volatile private var ready = false
    private var pending: (() -> Unit)? = null
    private var connectTimeout: Runnable? = null
    private var clockTimeout: Runnable? = null
    private var clockRequestId = 0
    private var clockAttempt = 0
    private var clockSource = ""
    private var liveKeepAlive: Runnable? = null
    private var liveOn = false
    private var liveRequested = false
    private var liveTick = 0
    private var cameraOn = false
    private var cameraKeepAlive: Runnable? = null
    private var onReadyOnce: (() -> Unit)? = null
    /** HR-log interval re-armed on every connect (kept in sync with the user's Control setting). */
    @Volatile var logIntervalMin: Int = 5

    // sync state
    private enum class Stage { HR, STEPS, SPO2, SLEEP, STRESS, HRV }
    private var stage = Stage.HR
    private var syncing = false
    /** Packets the transport could not deliver during the current sync. */
    private var syncWriteFailures = 0
    private var syncTimeout: Runnable? = null
    private var onSyncDone: ((SyncResult) -> Unit)? = null
    private val bigData = ByteArrayOutputStream()
    private val col = mutableMapOf<MetricType, TreeMap<Long, Int>>()
    private val sleepCol = TreeMap<Long, IntArray>()
    private val syncOffsets = ArrayDeque<Int>()
    private val stepsOffsets = ArrayDeque<Int>()
    private var curHrvDay = 0
    private var curInterval = 5
    private var curSize = 0
    private var curCount = 0
    private var curDayStart = 0L
    private var curDayIdx = 0

    companion object {
        /** Shown when an action needs a ring and the address is blank (no ring in use). */
        const val NO_RING = "No ring in use. Pick or add one in Settings, Ring."
        private const val CMD_BATTERY = 0x03
        private const val CMD_HR_LOG = 0x16
        private const val CMD_HR_READ = 0x15
        private const val CMD_STEPS = 0x43
        private const val CMD_STRESS = 0x37
        private const val CMD_HRV = 0x39
        private const val CMD_BIG_DATA = 0xBC
        private const val BD_SPO2 = 0x2A
        private const val BD_SLEEP = 0x27
        // Real-time HR — matches the QRing/Oudmon SDK exactly:
        //   start:  StartHeartRateReq.getSimpleReq(1) -> [0x69, type=1, sub=0]
        //   poll:   RealTimeHeartRate(3)              -> [0x1e, 3]  (cmd 30, ~1s keepalive)
        //   stop:   StopHeartRateReq.stopHeartRate(0) -> [0x6a, 1, 0, 0]
        // Value: 0x69 response is StartHeartRateRsp (type=[1] err=[2] hr=[3]); a 0x1e response
        // is RealTimeHeartRateRsp (hr=[1]).
        private const val CMD_HR_START = 0x69
        private const val CMD_HR_POLL = 0x1E
        private const val CMD_HR_POLL_RSP = 0x9E // 30 | 0x80 — the ring's reply to the poll
        private const val CMD_HR_STOP = 0x6A
        private const val HR_TYPE = 0x01
        // Camera shutter (Oudmon CameraReq/CameraNotifyRsp, cmd 0x02). We send:
        //   enter camera UI = [0x02, 4] · keep-screen-on keep-alive = [0x02, 5] · finish = [0x02, 6]
        // The ring notifies back on cmd 0x02 with action at byte[1]:
        //   1 = entered UI · 2 = TAKE PHOTO (the shake gesture) · 3 = finished.
        private const val CMD_CAMERA = 0x02
        private const val CAM_ENTER = 0x04
        private const val CAM_KEEP = 0x05
        private const val CAM_FINISH = 0x06
        private const val CAM_TAKE_PHOTO = 0x02
        private const val CAM_KEEPALIVE_MS = 2_000L
        private val HR_VALID = 30..220
        private const val CONNECT_TIMEOUT_MS = 12_000L
        private const val RECONNECT_DELAY_MS = 1_600L
        private const val CLOCK_ACK_TIMEOUT_MS = 750L
        private const val SYNC_STALL_MS = 8_000L
        private const val LIVE_KEEPALIVE_MS = 1_000L
        private const val LIVE_RENEW_TICKS = 33   // the ring measures in ~35s bursts, so re-trigger just before it idles
        private const val LIVE_TAG = "RingLive"
        private const val CLOCK_TAG = "RingClock"
        private const val HR_HISTORY_TAG = "RingHrHistory"
        private const val STEPS_TAG = "RingSteps"
    }

    // ---------- public actions ----------

    fun setInterval(min: Int, reconnectAfter: Boolean) {
        if (!hasRing()) return
        val m = min.coerceIn(1, 255)
        logIntervalMin = m
        status.value = "Setting $m min…"
        withRing {
            doWrite(buildSetPacket(m))
            if (reconnectAfter) {
                handler.postDelayed({ reconnect(m) }, 700)
            } else {
                // A single write-without-response can be silently dropped by the BLE stack — that's
                // how the interval gets "stuck" at its old value. Re-send once (spaced, so the stack
                // doesn't coalesce them), then read it back so the UI shows what the ring really holds.
                handler.postDelayed({ if (ready) doWrite(buildSetPacket(m)) }, 350)
                handler.postDelayed({ if (ready) doWrite(buildReadPacket()) }, 800)
            }
        }
    }

    /**
     * Force the measurement interval back to a known-good value when the ring is stuck (e.g. reads
     * 0 min / OFF and a plain set won't take). Does a clean reconnect — which re-pushes the clock and
     * re-arms HR logging from scratch — then reads the interval back to confirm it stuck.
     */
    fun resetInterval(min: Int) {
        if (!hasRing()) return
        val m = min.coerceIn(1, 255)
        logIntervalMin = m
        status.value = "Resetting measurement…"
        reconnect(m) { handler.postDelayed({ if (ready) doWrite(buildReadPacket()) }, 500) }
    }

    fun readInterval() { if (!hasRing()) return; status.value = "Reading…"; withRing { doWrite(buildReadPacket()) } }
    fun readBattery() { if (!hasRing()) return; withRing { doWrite(packet(byteArrayOf(CMD_BATTERY.toByte()))) } }

    /**
     * Set the ring to the phone's current local wall-clock and wait for the ring's cmd 0x01
     * acknowledgement. This protocol has no read-clock request, so acknowledgement is the strongest
     * available check that the new time was accepted.
     */
    fun checkAndSetTime() {
        if (!hasRing()) return
        val off = transport.unavailableReason()
        if (off != null) {
            status.value = "$off — turn it on"
            clockSync.value = ClockSyncInfo(ClockSyncState.FAILED, source = "manual")
            return
        }
        if (!ready) {
            clockSync.value = ClockSyncInfo(ClockSyncState.CONNECTING, source = "manual")
        }
        pending = { startClockSync("manual") }
        if (ready) runPending() else connect()
    }

    fun reconnect(applyMin: Int?, thenReady: (() -> Unit)? = null) {
        if (!hasRing()) return
        transport.unavailableReason()?.let { status.value = it; return }
        status.value = "Reconnecting…"
        onReadyOnce = thenReady
        closeGatt()
        handler.postDelayed({
            if (transport.unavailableReason() != null || mac.isBlank()) return@postDelayed
            pending = {
                if (applyMin != null) { doWrite(buildSetPacket(applyMin)); handler.postDelayed({ status.value = "✓ Set to $applyMin min (reconnected)" }, 350) }
                else doWrite(buildReadPacket())
            }
            connect()
        }, RECONNECT_DELAY_MS)
    }

    fun sync(onDone: (SyncResult) -> Unit) {
        if (syncing || !hasRing(syncStatus)) return
        onSyncDone = onDone
        syncStatus.value = "Syncing…"
        withRing {
            syncing = true; syncingState.value = true
            syncWriteFailures = 0
            col.clear(); sleepCol.clear()
            for (m in MetricType.entries) col[m] = TreeMap()
            stage = Stage.HR
            syncOffsets.clear(); syncOffsets.addAll(listOf(0, -1, -2))
            requestNextDay()
        }
    }

    /**
     * Start a real-time heart-rate stream. The ring needs a periodic "continue" nudge or it
     * stops sending, so we re-arm a keep-alive until [stopLiveHr]. Values arrive on [liveHr].
     * NOTE: exact real-time opcodes vary a little across firmware — verify on-device.
     */
    fun startLiveHr() {
        if (!hasRing(liveStatus)) return
        liveRequested = true
        liveStatus.value = "Connecting…"
        withRing {
            liveOn = true
            liveRequested = false
            liveHr.value = null
            liveTick = 0
            liveStatus.value = "Measuring — hold still, ~30s to lock"
            doWrite(packet(byteArrayOf(CMD_HR_START.toByte(), HR_TYPE.toByte(), 0x00)))
            scheduleLiveKeepAlive()
        }
    }

    fun stopLiveHr() {
        liveOn = false; liveRequested = false
        liveKeepAlive?.let { handler.removeCallbacks(it) }; liveKeepAlive = null
        if (ready) doWrite(packet(byteArrayOf(CMD_HR_STOP.toByte(), HR_TYPE.toByte(), 0, 0)))
        liveHr.value = null
        liveStatus.value = ""
    }

    private fun scheduleLiveKeepAlive() {
        liveKeepAlive?.let { handler.removeCallbacks(it) }
        liveKeepAlive = Runnable {
            if (liveOn && ready) {
                doWrite(packet(byteArrayOf(CMD_HR_POLL.toByte(), 0x03)))
                // The ring only measures in short bursts then idles, so cleanly restart the
                // measurement (stop then start) just before each burst ends to keep it going.
                if (++liveTick % LIVE_RENEW_TICKS == 0) {
                    doWrite(packet(byteArrayOf(CMD_HR_STOP.toByte(), HR_TYPE.toByte(), 0, 0)))
                    handler.postDelayed({ if (liveOn && ready) doWrite(packet(byteArrayOf(CMD_HR_START.toByte(), HR_TYPE.toByte(), 0x00))) }, 200)
                }
                scheduleLiveKeepAlive()
            }
        }
        handler.postDelayed(liveKeepAlive!!, LIVE_KEEPALIVE_MS)
    }

    // ---------- camera shutter ----------

    /**
     * Put the ring into camera mode: it shows a shutter icon and a shake now emits a "take photo"
     * gesture that fires [onCameraShutter]. A periodic keep-alive matches QRing (every 2 s).
     */
    fun enterCameraMode() {
        if (!hasRing()) return
        cameraOn = true
        cameraMode.value = true
        withRing {
            doWrite(packet(byteArrayOf(CMD_CAMERA.toByte(), CAM_ENTER.toByte())))
            scheduleCameraKeepAlive()
        }
    }

    fun exitCameraMode() {
        cameraOn = false; cameraMode.value = false
        cameraKeepAlive?.let { handler.removeCallbacks(it) }; cameraKeepAlive = null
        if (ready) doWrite(packet(byteArrayOf(CMD_CAMERA.toByte(), CAM_FINISH.toByte())))
    }

    private fun scheduleCameraKeepAlive() {
        cameraKeepAlive?.let { handler.removeCallbacks(it) }
        cameraKeepAlive = Runnable {
            if (cameraOn && ready) { doWrite(packet(byteArrayOf(CMD_CAMERA.toByte(), CAM_KEEP.toByte()))); scheduleCameraKeepAlive() }
        }
        handler.postDelayed(cameraKeepAlive!!, CAM_KEEPALIVE_MS)
    }

    // StartHeartRateRsp shares no opcode with this; camera notifies come back on cmd 0x02.
    private fun handleCameraNotify(r: ByteArray) {
        if (r.size < 2) return
        Log.d(LIVE_TAG, "camera <- ${hex(r)}")
        if ((r[1].toInt() and 0xFF) == CAM_TAKE_PHOTO) { status.value = "📷 Shutter"; onCameraShutter?.invoke() }
    }

    fun disconnect() = closeGatt()

    /**
     * Use another ring from now on. Drops the current link and everything read from the old ring; a
     * running sync ends and hands over what it already received. The next action connects to [next].
     */
    fun switchRing(next: String) {
        if (next == mac) return
        pending = null; onReadyOnce = null; liveRequested = false
        closeGatt()
        if (syncing) finishSync("Sync stopped: ring changed") else syncStatus.value = ""
        battery.value = null; interval.value = null; clockSync.value = ClockSyncInfo()
        liveStatus.value = ""
        status.value = "Ready"
        if (next.isBlank()) { cameraOn = false; cameraMode.value = false }
        _activeMac.value = next
    }

    /** False, and says so in [line], when there is no ring to talk to. */
    private fun hasRing(line: MutableStateFlow<String> = status): Boolean {
        if (mac.isNotBlank()) return true
        line.value = NO_RING
        return false
    }

    /**
     * Switch to another link (debug builds use this for the fake ring and the PC bridge). Drops the
     * current connection; the next action connects through [next].
     */
    fun useTransport(next: RingTransport) {
        if (next === transport) return
        closeGatt()
        transport = next
        status.value = "Ready"
    }

    // ---------- connection ----------

    private fun withRing(action: () -> Unit) {
        pending = action
        transport.unavailableReason()?.let { status.value = "$it — turn it on"; return }
        if (ready) runPending() else connect()
    }

    private fun runPending() { val p = pending; pending = null; p?.invoke() }

    private fun connect() {
        if (connecting) return
        connecting = true; conn.value = Conn.CONNECTING; status.value = "Connecting to ring…"
        try {
            transport.connect(mac, link)
        } catch (e: Exception) {
            connecting = false
            status.value = "Connect error"
            failClockSyncIfPending()
            return
        }
        cancelConnectTimeout()
        connectTimeout = Runnable {
            if (connecting && !ready) {
                connecting = false; closeGatt()
                status.value = "Couldn't reach the ring — wake it & close the QRing app."
                if (liveRequested) { liveRequested = false; liveStatus.value = "Couldn't reach the ring — wear it & close QRing" }
            }
        }
        handler.postDelayed(connectTimeout!!, CONNECT_TIMEOUT_MS)
    }

    private fun cancelConnectTimeout() { connectTimeout?.let { handler.removeCallbacks(it) }; connectTimeout = null }

    private fun onReady() {
        cancelConnectTimeout(); ready = true; connecting = false; conn.value = Conn.CONNECTED
        status.value = "Connected ✓"
        // Match QRing: push the phone's wall-clock to the ring on every connect and require its
        // acknowledgement. Give freshly booted firmware a moment to settle, then retry the clock
        // packet once before any other initialization traffic.
        handler.postDelayed({ startClockSync("connection") }, 500)
        // Re-arm HR logging every connect, like QRing does. Without this the ring can quietly stop
        // writing HR history (its other metrics keep logging), leaving heart rate frozen days back.
        handler.postDelayed({ rearmHrLogging() }, 2_200)
        // Run on the main handler so the sync accumulator and the (also main-posted) BLE
        // responses share one thread. Battery only when idle, to not collide with the sync's first request.
        handler.postDelayed({ if (pending != null) runPending() else readBatteryNow() }, 2_450)
        // Read the interval back (spaced after the rearm write) so Settings shows what the ring
        // actually holds — surfaces a stuck 0/OFF instead of the app assuming its own last value.
        handler.postDelayed({ if (ready && !syncing) doWrite(buildReadPacket()) }, 2_650)
        // If the user left camera mode on, re-arm it after a reconnect.
        if (cameraOn) handler.postDelayed({
            if (ready) {
                doWrite(packet(byteArrayOf(CMD_CAMERA.toByte(), CAM_ENTER.toByte())))
                scheduleCameraKeepAlive()
            }
        }, 3_050)
        // One-shot hook (e.g. sync-after-reconnect), run after initialization and the pending action.
        onReadyOnce?.let { val f = it; onReadyOnce = null; handler.postDelayed({ f() }, 2_850) }
    }

    private fun readBatteryNow() { doWrite(packet(byteArrayOf(CMD_BATTERY.toByte()))) }

    /** Push the current local wall-clock to the ring and retry once unless cmd 0x01 is acknowledged. */
    private fun startClockSync(source: String) {
        if (!ready) {
            clockSync.value = ClockSyncInfo(ClockSyncState.FAILED, source = source)
            return
        }
        clockTimeout?.let { handler.removeCallbacks(it) }
        clockSource = source
        clockAttempt = 1
        val requestId = ++clockRequestId
        clockSync.value = ClockSyncInfo(ClockSyncState.SETTING, source = source)
        Log.d(CLOCK_TAG, "Setting ring time ($source), attempt 1")
        writeClockPacket()
        scheduleClockTimeout(requestId)
    }

    private fun writeClockPacket() {
        if (ready) {
            val clockPacket = packet(RingProtocol.setTimeHeader())
            Log.d(CLOCK_TAG, "Writing phone date/time: ${hex(clockPacket)}")
            doWrite(clockPacket)
        }
    }

    private fun scheduleClockTimeout(requestId: Int) {
        clockTimeout = Runnable {
            if (requestId != clockRequestId || clockSync.value.state != ClockSyncState.SETTING) return@Runnable
            if (clockAttempt == 1 && ready && !syncing) {
                clockAttempt = 2
                Log.d(CLOCK_TAG, "No acknowledgement yet; retrying ring time ($clockSource)")
                writeClockPacket()
                scheduleClockTimeout(requestId)
            } else {
                clockTimeout = null
                clockSync.value = ClockSyncInfo(ClockSyncState.FAILED, source = clockSource)
                Log.w(CLOCK_TAG, "Ring did not acknowledge time update ($clockSource)")
                if (clockSource == "manual") status.value = "Ring did not confirm the time update"
            }
        }
        handler.postDelayed(clockTimeout!!, CLOCK_ACK_TIMEOUT_MS)
    }

    private fun handleClockAck() {
        if (clockSync.value.state != ClockSyncState.SETTING) return
        clockTimeout?.let { handler.removeCallbacks(it) }
        clockTimeout = null
        Log.d(CLOCK_TAG, "Ring acknowledged time update ($clockSource)")
        clockSync.value = ClockSyncInfo(
            state = ClockSyncState.CONFIRMED,
            confirmedAtMs = System.currentTimeMillis(),
            source = clockSource,
        )
        if (clockSource == "manual") status.value = "Ring time synced ✓"
    }

    private fun failClockSyncIfPending() {
        val current = clockSync.value
        if (current.state == ClockSyncState.CONNECTING || current.state == ClockSyncState.SETTING) {
            clockTimeout?.let { handler.removeCallbacks(it) }
            clockTimeout = null
            clockSync.value = ClockSyncInfo(ClockSyncState.FAILED, source = current.source)
        }
    }

    /** Re-enable HR history logging at [logIntervalMin] (Colmi set-HR-log, cmd 0x16 sub 0x02). */
    private fun rearmHrLogging() { if (ready) doWrite(buildSetPacket(logIntervalMin.coerceIn(1, 255))) }

    // Link events arrive on the transport's thread, as the GATT callbacks always did. Packets are
    // posted to the handler so all response parsing runs on one thread (see onReady).
    private val link = object : RingTransport.Listener {
        override fun onLinkUp() { status.value = "Discovering…" }

        override fun onReady(hasBigData: Boolean) {
            this@RingBle.hasBigData = hasBigData
            this@RingBle.onReady()
        }

        override fun onSetupFailed(reason: String) {
            connecting = false
            status.value = reason
            failClockSyncIfPending()
        }

        override fun onDisconnected() {
            val failedWhileConnecting = connecting && !ready
            connecting = false; ready = false; hasBigData = false
            conn.value = Conn.DISCONNECTED
            failClockSyncIfPending()
            if (failedWhileConnecting) {
                status.value = "Couldn't reach the ring — wake it & close the QRing app."
                if (liveRequested) {
                    liveRequested = false
                    liveStatus.value = "Couldn't reach the ring — wake it & close QRing"
                }
            } else if (liveOn) {
                liveStatus.value = "Ring disconnected — tap Stop, then Measure to retry"
            }
        }

        override fun onPacket(channel: RingTransport.Channel, data: ByteArray) {
            handler.post { if (channel == RingTransport.Channel.BIG_DATA) onBigData(data) else handleResponse(data) }
        }

        override fun onWriteFailed(channel: RingTransport.Channel, reason: String) {
            handler.post {
                Log.w("RingBle", "Write on ${channel.name} not delivered: $reason")
                if (syncing) syncWriteFailures++
            }
        }
    }

    // ---------- V1 responses ----------

    private fun handleResponse(r: ByteArray) {
        if (r.isEmpty()) return
        when (r[0].toInt() and 0xFF) {
            0x01 -> handleClockAck()
            CMD_CAMERA -> handleCameraNotify(r)
            CMD_BATTERY -> if (r.size >= 3) battery.value = BatteryInfo(r[1].toInt() and 0xFF, (r[2].toInt() and 0xFF) == 1)
            CMD_HR_LOG -> if (r.size >= 4) interval.value = IntervalInfo((r[2].toInt() and 0xFF) == 1, r[3].toInt() and 0xFF).also {
                status.value = "Ring is set to ${it.minutes} min (${if (it.enabled) "ON" else "OFF"})"
            }
            CMD_HR_READ -> handleHrPacket(r)
            CMD_STEPS -> handleStepsPacket(r)
            CMD_STRESS -> handleStressPacket(r)
            CMD_HRV -> handleHrvPacket(r)
            CMD_HR_START -> handleLivePacket(r)
            CMD_HR_POLL, CMD_HR_POLL_RSP -> handleLivePoll(r)
            else -> if (liveOn) Log.d(LIVE_TAG, "other <- ${hex(r)}")
        }
    }

    // StartHeartRateRsp: [0x69, type, err, hr, …]
    private fun handleLivePacket(r: ByteArray) {
        if (!liveOn) return
        Log.d(LIVE_TAG, "recv <- ${hex(r)}")
        if (r.size < 4) return
        val bpm = r[3].toInt() and 0xFF
        if (bpm in HR_VALID) { liveHr.value = bpm; liveStatus.value = "Live" }
        else if (liveHr.value == null) liveStatus.value = "Measuring — hold still, ~30s to lock"
    }

    // RealTimeHeartRateRsp (cmd 30, replied as 0x9e): [0x9e, hr, …]. 0xEE = warming up.
    private fun handleLivePoll(r: ByteArray) {
        if (!liveOn || r.size < 2) return
        Log.d(LIVE_TAG, "poll <- ${hex(r)}")
        val bpm = r[1].toInt() and 0xFF
        if (bpm in HR_VALID) { liveHr.value = bpm; liveStatus.value = "Live" }
        else if (liveHr.value == null) liveStatus.value = "Measuring — hold still, ~30s to lock"
    }

    private fun hex(b: ByteArray) = RingProtocol.hex(b)

    private fun addSample(m: MetricType, epoch: Long, value: Int) { col[m]?.put(epoch, value) }

    // ---------- sync stages ----------

    private fun requestNextDay() {
        val off = syncOffsets.removeFirstOrNull()
        if (off == null) { startSteps(); return }
        curSize = 0; curCount = 0; curDayIdx = 0; curDayStart = midnight(off)
        val request = packet(hrReadPayload(curDayStart))
        Log.d(
            HR_HISTORY_TAG,
            "Requesting dayOffset=$off localStart=$curDayStart wire=${RingProtocol.localWallEpoch(curDayStart)} -> ${hex(request)}",
        )
        scheduleStall(); doWrite(request)
    }

    private fun handleHrPacket(r: ByteArray) {
        if (!syncing || r.size < 15) return
        Log.d(HR_HISTORY_TAG, "HR <- ${hex(r)}")
        scheduleStall()
        when (r[1].toInt() and 0xFF) {
            0xFF -> requestNextDay()
            0 -> {
                curSize = r[2].toInt() and 0xFF
                curInterval = (r[3].toInt() and 0xFF).coerceAtLeast(1)
                curCount = 0
                curDayIdx = 0
                Log.d(HR_HISTORY_TAG, "History header packets=$curSize interval=$curInterval")
                if (curSize == 0) requestNextDay()
            }
            1 -> {
                // The request already identifies the phone-local day being fetched. A ring whose
                // battery died can return a stale day in this field even after accepting a new
                // clock command. Keep the requested date, as Gadgetbridge does, so today's samples
                // cannot be silently filed under yesterday.
                val ringDayStart = le32(r, 2)
                val expectedWireDay = RingProtocol.localWallEpoch(curDayStart)
                if (ringDayStart != expectedWireDay) {
                    Log.w(HR_HISTORY_TAG, "Ignoring unexpected HR day $ringDayStart; expected $expectedWireDay")
                }
                for (i in 6..14) addHr(r[i])
                curCount++
                if (curCount >= curSize - 1) requestNextDay()
            }
            else -> { for (i in 2..14) addHr(r[i]); curCount++; if (curCount >= curSize - 1) requestNextDay() }
        }
    }

    private fun addHr(byte: Byte) {
        val bpm = byte.toInt() and 0xFF
        val ts = curDayStart + curDayIdx.toLong() * curInterval * 60
        curDayIdx++
        if (bpm in 1..250 && ts <= System.currentTimeMillis() / 1000 + 60) addSample(MetricType.HR, ts, bpm)
    }

    private fun startSteps() { stage = Stage.STEPS; syncStatus.value = "Syncing steps…"; stepsOffsets.clear(); stepsOffsets.addAll(listOf(0, 1, 2)); requestNextStepsDay() }

    private fun requestNextStepsDay() {
        val d = stepsOffsets.removeFirstOrNull()
        if (d == null) { startSpo2(); return }
        scheduleStall(); doWrite(packet(byteArrayOf(CMD_STEPS.toByte(), d.toByte(), 0x0f, 0x00, 0x5f, 0x01)))
    }

    // Steps record: [0x43, year, month, day, slot, index, count, cal(2), steps(2), dist(2)].
    private fun handleStepsPacket(r: ByteArray) {
        // Byte 6 is the last one needed to know whether this record ends the day.
        if (!syncing || stage != Stage.STEPS || r.size < 7) return
        scheduleStall()
        when (r[1].toInt() and 0xFF) { 0xFF -> { requestNextStepsDay(); return }; 0xF0 -> return }
        // A record that cannot be read is dropped alone, so a bad last record still ends its day.
        val ts = if (r.size >= 11) RingProtocol.stepsSlotEpoch(r[1], r[2], r[3], r[4]) else null
        if (ts != null) addSample(MetricType.STEPS, ts, u16(r, 9))
        else Log.w(STEPS_TAG, "Skipping unreadable steps record: ${hex(r)}")
        if ((r[5].toInt() and 0xFF) >= (r[6].toInt() and 0xFF) - 1) requestNextStepsDay()
    }

    private fun startSpo2() {
        stage = Stage.SPO2; syncStatus.value = "Syncing SpO2…"
        if (!hasBigData) { startStress(); return }
        bigData.reset(); scheduleStall()
        writeV2(byteArrayOf(CMD_BIG_DATA.toByte(), BD_SPO2.toByte(), 0x01, 0x00, 0xFF.toByte(), 0x00, 0xFF.toByte()))
    }

    private fun startSleep() {
        stage = Stage.SLEEP; syncStatus.value = "Syncing sleep…"
        if (!hasBigData) { startStress(); return }
        bigData.reset(); scheduleStall()
        writeV2(byteArrayOf(CMD_BIG_DATA.toByte(), BD_SLEEP.toByte(), 0x01, 0x00, 0xFF.toByte(), 0x00, 0xFF.toByte()))
    }

    private fun onBigData(v: ByteArray) {
        if (liveOn) Log.d(LIVE_TAG, "v2 <- ${hex(v)}")
        if (!syncing) return
        scheduleStall()
        bigData.write(v)
        val buf = bigData.toByteArray()
        if (buf.isNotEmpty() && (buf[0].toInt() and 0xFF) != CMD_BIG_DATA) { bigData.reset(); return }
        if (buf.size < 6) return
        val len = u16(buf, 2)
        if (buf.size < len + 6) return
        bigData.reset()
        when (buf[1].toInt() and 0xFF) {
            BD_SPO2 -> { parseSpo2(buf, len); startSleep() }
            BD_SLEEP -> { parseSleep(buf, len); startStress() }
        }
    }

    private fun parseSpo2(v: ByteArray, len: Int) {
        var i = 6; var daysAgo = -1
        while (daysAgo != 0 && i - 6 < len && i < v.size) {
            daysAgo = v[i].toInt() and 0xFF; i++
            for (hour in 0..23) {
                if (i + 1 >= v.size) break
                val mn = v[i].toInt() and 0xFF; i++
                val mx = v[i].toInt() and 0xFF; i++
                if (mn > 0 && mx > 0) addSample(MetricType.SPO2, midnight(-daysAgo) + hour * 3600L, Math.round((mn + mx) / 2.0f))
                if (i - 6 >= len) break
            }
        }
    }

    private fun parseSleep(v: ByteArray, len: Int) {
        if (len < 2 || v.size < 7) return
        val days = v[6].toInt() and 0xFF
        var i = 7
        for (d in 0 until days) {
            if (i + 5 >= v.size) break
            val daysAgo = v[i].toInt() and 0xFF; i++
            val dayBytes = v[i].toInt() and 0xFF; i++
            val sStart = u16(v, i); i += 2
            val sEnd = u16(v, i); i += 2
            var stageStart = midnight(-daysAgo) + (if (sStart > sEnd) sStart - 1440 else sStart) * 60L
            var j = 4
            while (j < dayBytes && i + 1 < v.size) {
                val type = v[i].toInt() and 0xFF
                val mins = v[i + 1].toInt() and 0xFF
                i += 2; j += 2
                if (mins > 0) { sleepCol[stageStart] = intArrayOf(type, mins); stageStart += mins * 60L }
            }
        }
    }

    private fun startStress() { stage = Stage.STRESS; syncStatus.value = "Syncing stress…"; scheduleStall(); doWrite(packet(byteArrayOf(CMD_STRESS.toByte()))) }

    private fun handleStressPacket(r: ByteArray) {
        if (!syncing || stage != Stage.STRESS || r.size < 2) return
        scheduleStall()
        val nr = r[1].toInt() and 0xFF
        if (nr == 0xFF) { startHrv(); return }
        if (nr == 0) return
        val start = if (nr == 1) 3 else 2
        val prev = if (nr > 1) 12 * 30 + (nr - 2) * 13 * 30 else 0
        for (i in start until r.size - 1) { val vv = r[i].toInt() and 0xFF; if (vv != 0) addSample(MetricType.STRESS, midnight(0) + (prev + (i - start) * 30) * 60L, vv) }
        if (nr >= 4) startHrv()
    }

    private fun startHrv() { stage = Stage.HRV; curHrvDay = 0; syncStatus.value = "Syncing HRV…"; requestHrvDay() }
    private fun requestHrvDay() { scheduleStall(); doWrite(packet(byteArrayOf(CMD_HRV.toByte(), curHrvDay.toByte(), 0x00, 0x00, 0x00))) }
    private fun nextHrvDay() { curHrvDay++; if (curHrvDay <= 2) requestHrvDay() else finishSync() }

    private fun handleHrvPacket(r: ByteArray) {
        if (!syncing || stage != Stage.HRV || r.size < 2) return
        scheduleStall()
        val nr = r[1].toInt() and 0xFF
        if (nr == 0xFF) { nextHrvDay(); return }
        if (nr == 0) return
        val start = if (nr == 1) 3 else 2
        val prev = if (nr > 1) 12 * 30 + (nr - 2) * 13 * 30 else 0
        for (i in start until r.size - 1) { val vv = r[i].toInt() and 0xFF; if (vv != 0) addSample(MetricType.HRV, midnight(-curHrvDay) + (prev + (i - start) * 30) * 60L, vv) }
        if (nr >= 4) nextHrvDay()
    }

    private fun finishSync(stopped: String? = null) {
        cancelStall()
        if (!syncing) return
        syncing = false
        val samples = mutableListOf<MetricSample>()
        val counts = mutableMapOf<MetricType, Int>()
        for (m in MetricType.entries) {
            val map = col[m] ?: TreeMap()
            counts[m] = map.size
            for ((e, vv) in map) samples += MetricSample(m, e, vv)
        }
        val sleep = sleepCol.map { SleepSegment(it.key, it.value[0], it.value[1]) }
        val result = SyncResult(samples, sleep, counts, sleep.size)
        val summary = MetricType.entries.joinToString("·") { "${it.short} ${counts[it] ?: 0}" } + " · Sleep ${sleep.size}"
        syncStatus.value = if (stopped != null) "$stopped  $summary"
        else if (syncWriteFailures == 0) "Synced ✓  $summary"
        else "Synced with errors: $syncWriteFailures request(s) not sent  $summary"
        // A sync can happen on a long-lived connection, so refresh the clock before resuming any
        // live stream that was paused for the data transfer.
        if (conn.value == Conn.CONNECTED) startClockSync("sync")
        // Keep the shared live stream paused until both clock attempts have had time to finish.
        handler.postDelayed({ syncingState.value = false }, CLOCK_ACK_TIMEOUT_MS * 2 + 100)
        handler.post { onSyncDone?.invoke(result) }
        handler.postDelayed({ if (conn.value == Conn.CONNECTED) readBatteryNow() }, 1_000)
    }

    private fun scheduleStall() { cancelStall(); syncTimeout = Runnable { if (syncing) stageTimedOut() }; handler.postDelayed(syncTimeout!!, SYNC_STALL_MS) }
    private fun cancelStall() { syncTimeout?.let { handler.removeCallbacks(it) }; syncTimeout = null }
    private fun stageTimedOut() {
        when (stage) {
            // A single day's HR or steps read stalling shouldn't abandon the whole metric — try the next day.
            Stage.HR -> if (syncOffsets.isNotEmpty()) requestNextDay() else startSteps()
            Stage.STEPS -> if (stepsOffsets.isNotEmpty()) requestNextStepsDay() else startSpo2()
            Stage.SPO2 -> startSleep()
            Stage.SLEEP -> startStress(); Stage.STRESS -> startHrv(); Stage.HRV -> finishSync()
        }
    }

    // ---------- writes / helpers ----------

    private fun doWrite(pkt: ByteArray) { if (ready) transport.write(RingTransport.Channel.COMMAND, pkt) }

    private fun writeV2(pkt: ByteArray) { if (ready && hasBigData) transport.write(RingTransport.Channel.BIG_DATA, pkt) }

    private fun buildSetPacket(min: Int) = packet(byteArrayOf(0x16, 0x02, 0x01, (min and 0xFF).toByte()))
    private fun buildReadPacket() = packet(byteArrayOf(0x16, 0x01))
    private fun hrReadPayload(epoch: Long): ByteArray {
        val ts = RingProtocol.localWallEpoch(epoch).toInt()
        return byteArrayOf(CMD_HR_READ.toByte(), (ts and 0xFF).toByte(), ((ts ushr 8) and 0xFF).toByte(), ((ts ushr 16) and 0xFF).toByte(), ((ts ushr 24) and 0xFF).toByte())
    }

    // Wire-format helpers live in RingProtocol; these thin delegates keep the call sites tidy.
    private fun packet(head: ByteArray) = RingProtocol.packet(head)
    private fun u16(r: ByteArray, off: Int) = RingProtocol.u16(r, off)
    private fun le32(r: ByteArray, off: Int) = RingProtocol.le32(r, off)
    private fun midnight(dayOffset: Int) = RingProtocol.midnight(dayOffset)

    private fun closeGatt() {
        cancelConnectTimeout()
        failClockSyncIfPending()
        liveOn = false; liveKeepAlive?.let { handler.removeCallbacks(it) }; liveKeepAlive = null; liveHr.value = null
        cameraKeepAlive?.let { handler.removeCallbacks(it) }; cameraKeepAlive = null
        try { transport.disconnect() } catch (_: Exception) {}
        hasBigData = false; ready = false; connecting = false; conn.value = Conn.DISCONNECTED
    }
}
