package com.krejci.halo.ui

import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.krejci.halo.BuildConfig
import com.krejci.halo.CameraShutterService
import com.krejci.halo.HrLoggingService
import com.krejci.halo.Notifier
import com.krejci.halo.ble.Conn
import com.krejci.halo.ble.DebugTransports
import com.krejci.halo.ble.GattTransport
import com.krejci.halo.ble.RingBle
import com.krejci.halo.data.ActivityType
import com.krejci.halo.data.BackupService
import com.krejci.halo.data.MetricType
import com.krejci.halo.data.RestoreSummary
import com.krejci.halo.data.RingRepository
import com.krejci.halo.data.SyncResult
import com.krejci.halo.data.UserProfile
import com.krejci.halo.data.UserProfileStore
import com.krejci.halo.data.WorkoutEntity
import com.krejci.halo.domain.AlertEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class ScannedRing(val mac: String, val name: String, val rssi: Int)

/** Why the last attempt to add a ring did not work. Home and Settings show a card for each. */
enum class ScanProblem { PERMISSION_DENIED, BLUETOOTH_OFF, NO_RING }

class RingViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("halo", Context.MODE_PRIVATE)
    private val repo = RingRepository(app)

    // Real BLE unless a debug build picked the fake ring or the PC bridge (docs/ring-bridge.md).
    val ble = RingBle(
        DebugTransports.create(app) ?: GattTransport(app),
        prefs.getString("active_mac", null) ?: BuildConfig.RING_MAC,
    )

    // ---- debug builds: which link reaches the ring ----
    var transportMode by mutableStateOf(DebugTransports.mode(app))
        private set
    fun transportLabel(): String = DebugTransports.describe(getApplication())
    fun selectTransport(mode: String) {
        if (!DebugTransports.AVAILABLE || mode == transportMode) return
        val app = getApplication<Application>()
        DebugTransports.setMode(app, mode)
        transportMode = mode
        ble.useTransport(DebugTransports.create(app) ?: GattTransport(app))
        // The old link took the live stream down with it; start it again on the new one.
        streamOn = false
        reconcileStream()
    }

    val conn = ble.conn
    val activeMac = ble.activeMac
    val status = ble.status
    val battery = ble.battery
    val interval = ble.interval
    val clockSync = ble.clockSync
    val syncing = ble.syncingState
    val syncStatus = ble.syncStatus
    val liveHr = ble.liveHr
    val liveStatus = ble.liveStatus
    val cameraMode = ble.cameraMode
    /** Whether the accessibility service that taps the shutter is enabled. */
    val a11yConnected = CameraShutterService.connected

    // ---- feedback: one-shot snackbar messages, and the line shown while a ring action runs ----
    private val messages = Channel<UiMessage>(capacity = 16)
    /** Final results for the snackbar. Each message is delivered once (not replayed after rotation). */
    val events = messages.receiveAsFlow()
    fun notify(message: UiMessage) { messages.trySend(message) }
    fun notify(text: String) = notify(UiMessage(text))

    /** The ring action that is waiting for an answer, and what to show for it while it runs. */
    val actionProgress = MutableStateFlow<ActionProgress?>(null)
    private var pendingTimeout: Job? = null
    private val tracker = RingActionTracker(
        emit = ::notify,
        progress = { actionProgress.value = it },
        onEnd = { pendingTimeout?.cancel(); pendingTimeout = null },
    )

    /**
     * Runs a ring action and follows it to a result. Refused while another action is waiting. The
     * values the call sets are checked at once, because an equal value is not announced again.
     */
    private fun ringAction(action: RingAction, call: () -> Unit) {
        if (!tracker.begin(action, lastInterval)) return
        pendingTimeout = viewModelScope.launch { delay(RingFeedback.TIMEOUT_MS); tracker.timeout() }
        call()
        tracker.recheck(ble.status.value, ble.clockSync.value.state)
    }

    /** Run a failed ring action again (the Retry button of a snackbar). */
    fun retry(action: RingAction) = when (action) {
        RingAction.SET_INTERVAL -> setInterval(lastInterval)
        RingAction.RESET -> resetMeasurement()
        RingAction.CHECK -> readInterval()
        RingAction.RECONNECT -> reconnect()
        RingAction.CLOCK -> checkAndSetTime()
    }

    // ---- user profile ----
    private val profileStore = UserProfileStore(prefs)
    val profile = MutableStateFlow(profileStore.load())
    fun saveProfile(p: UserProfile) { profileStore.save(p); profile.value = p }

    // ---- backup / restore (full-fidelity JSON, survives uninstall/reinstall) ----
    private val backup = BackupService(app)
    suspend fun exportBackup(): String = backup.exportJson()
    /** What the Back up and Restore rows say. Backup and restore run here, so leaving the page does not cancel them. */
    val backupStatus = MutableStateFlow("")
    val restoreStatus = MutableStateFlow("")
    val dataBusy = MutableStateFlow(false)

    fun backupTo(uri: android.net.Uri) {
        if (dataBusy.value) return
        dataBusy.value = true; backupStatus.value = "Backing up…"
        viewModelScope.launch {
            val ok = runCatching {
                val json = exportBackup()
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
                    ?: error("no stream")
            }.isSuccess
            backupStatus.value = if (ok) "Backed up. Keep this file safe." else "Backup failed."
            dataBusy.value = false
            notify(RingFeedback.backupResult(ok))
        }
    }

    fun restoreFrom(uri: android.net.Uri) {
        if (dataBusy.value) return
        dataBusy.value = true; restoreStatus.value = "Restoring…"
        viewModelScope.launch {
            val records = runCatching {
                val text = getApplication<Application>().contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: error("no stream")
                importBackup(text).total
            }.getOrNull()
            restoreStatus.value = if (records != null) "Restored $records records." else "Restore failed. Is it a Halo backup file?"
            dataBusy.value = false
            notify(RingFeedback.restoreResult(records))
        }
    }
    suspend fun importBackup(text: String): RestoreSummary {
        val summary = backup.importJson(text)
        profile.value = profileStore.load() // DB flows refresh themselves; profile is prefs-backed
        return summary
    }

    // ---- real-time workout session ----
    val workoutActive = MutableStateFlow(false)
    val workoutSamples = MutableStateFlow<List<Int>>(emptyList())
    val workoutStart = MutableStateFlow(0L)
    private var workoutType = ActivityType.WORKOUT

    var autoReconnect by mutableStateOf(prefs.getBoolean("auto_reconnect", false))
        private set
    var lastInterval by mutableStateOf(prefs.getInt("last_interval", 5))
        private set
    var lastSync by mutableStateOf(prefs.getLong("last_sync", 0L))
        private set

    // ---- appearance (theme mode + accent) ----
    var themeMode by mutableStateOf(ThemeMode.fromName(prefs.getString("theme_mode", null)))
        private set
    var accent by mutableStateOf(Accent.from(prefs.getString("accent", null)))
        private set
    fun updateThemeMode(m: ThemeMode) { themeMode = m; prefs.edit().putString("theme_mode", m.name).apply() }
    fun updateAccent(a: Accent) { accent = a; prefs.edit().putString("accent", a.name).apply() }

    // ---- HR alert settings ----
    var hrAlertsEnabled by mutableStateOf(prefs.getBoolean("hr_alerts", true))
        private set
    var hrSpike by mutableStateOf(prefs.getInt("hr_spike", 120))
        private set
    fun setHrAlerts(b: Boolean) {
        hrAlertsEnabled = b; prefs.edit().putBoolean("hr_alerts", b).apply()
        notify(RingFeedback.alertsToggled(b))
    }
    fun updateHrSpike(v: Int) { hrSpike = v.coerceIn(90, 220); prefs.edit().putInt("hr_spike", hrSpike).apply() }

    // ---- continuous live-HR logging ----
    // This ring's on-device HR history is unreliable (stalls / overwrites / mis-slots today's
    // readings), so we log HR ourselves from the live sensor and store it under the phone's clock.
    // When on, a single continuous stream stays running while the app is open (shared with the
    // Activity workout and the Stats "Measure" toggle) and a sample is recorded every minute.
    var passiveHrEnabled by mutableStateOf(prefs.getBoolean("passive_hr", true))
        private set
    fun setPassiveHr(b: Boolean) {
        if (passiveHrEnabled == b) return
        passiveHrEnabled = b; prefs.edit().putBoolean("passive_hr", b).apply()
        reconcileStream(); updateLoggingService()
    }
    /** Whether the keep-alive foreground service (and its notification) is currently live. */
    val loggingServiceRunning = HrLoggingService.running
    /** Run the foreground service (process-keep-alive) exactly while continuous logging is on. */
    private fun updateLoggingService() {
        val app = getApplication<Application>()
        if (passiveHrEnabled) HrLoggingService.start(app) else HrLoggingService.stop(app)
    }
    /**
     * Bring the keep-alive notification back if it was dismissed or its service was killed. Turns
     * continuous logging on if it was off, otherwise just re-posts the notification. Safe to call
     * from the UI (foreground), where starting a foreground service is always allowed.
     */
    fun restartLoggingService() {
        val was = passiveHrEnabled
        if (!was) setPassiveHr(true) else HrLoggingService.start(getApplication())
        notify(RingFeedback.keepAliveShown(was))
    }
    // Keeps the toggle in sync when the notification's "Stop" turns logging off from outside the UI.
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "passive_hr") {
            val v = prefs.getBoolean("passive_hr", true)
            if (v != passiveHrEnabled) { passiveHrEnabled = v; reconcileStream(); updateLoggingService() }
        }
    }
    private var manualHr = false          // Stats "Measure" toggle wants the stream
    @Volatile private var streamOn = false // whether the shared live stream is currently running
    private var samplerJob: Job? = null
    private var lastAppHrSavedEpoch = 0L

    /** Whoever needs the sensor: a workout, a manual measure, or continuous logging — but never mid-sync. */
    private fun wantStream() = ble.mac.isNotBlank() && !syncing.value && (workoutActive.value || manualHr || passiveHrEnabled)

    /** Start or stop the one shared live-HR stream to match [wantStream]. Idempotent. */
    private fun reconcileStream() {
        val want = wantStream()
        if (want && !streamOn) { streamOn = true; ble.startLiveHr() }
        else if (!want && streamOn) { streamOn = false; ble.stopLiveHr() }
    }

    /** While the stream runs and logging is on, store one HR reading a minute under the phone clock. */
    private fun startHrSampler() {
        samplerJob?.cancel()
        samplerJob = viewModelScope.launch {
            while (isActive) {
                delay(60_000)
                // Recover the shared stream if the link dropped, then log the current reading.
                if (conn.value == Conn.DISCONNECTED) streamOn = false
                reconcileStream()
                if (passiveHrEnabled && streamOn) ble.liveHr.value?.let { bpm ->
                    if (bpm in 30..220) {
                        saveAppHr(bpm, minGapSeconds = 55)
                    }
                }
            }
        }
    }

    /** Save live HR under the phone clock, with a cadence guard to avoid duplicate rows. */
    private suspend fun saveAppHr(bpm: Int, minGapSeconds: Long) {
        val now = System.currentTimeMillis() / 1000
        if (now - lastAppHrSavedEpoch < minGapSeconds) return
        repo.insertAppSample(MetricType.HR, now, bpm)
        lastAppHrSavedEpoch = now
        repo.exportCsvs()
    }

    // ---- auto-sync (while the app is open) ----
    var autoSyncEnabled by mutableStateOf(prefs.getBoolean("auto_sync", false))
        private set
    private var autoSyncJob: Job? = null
    fun setAutoSync(b: Boolean) {
        autoSyncEnabled = b; prefs.edit().putBoolean("auto_sync", b).apply()
        if (b) startAutoSync() else { autoSyncJob?.cancel(); autoSyncJob = null }
    }
    /**
     * Pull the ring's stored metrics periodically. HR is handled continuously by the live stream when
     * that's on, so we sync the slower metrics every ~10 min then (each sync briefly pauses the
     * stream); otherwise we track the HR-logging interval.
     */
    private fun startAutoSync() {
        autoSyncJob?.cancel()
        autoSyncJob = viewModelScope.launch {
            while (isActive) {
                // Ring history is stored in 5-minute slots. Syncing every 90 seconds when the
                // requested measurement interval is 1 minute only interrupts measurement cycles
                // and cannot reveal data any sooner.
                val mins = if (passiveHrEnabled) 10 else lastInterval.coerceIn(5, 255)
                delay(mins * 60_000L + 30_000L)
                if (autoSyncEnabled && !workoutActive.value && !syncing.value && !manualHr) sync()
            }
        }
    }

    val scanResults = MutableStateFlow<List<ScannedRing>>(emptyList())
    val scanning = MutableStateFlow(false)
    /** Set when a scan could not start or found nothing; cleared when the next scan starts. */
    val scanProblem = MutableStateFlow<ScanProblem?>(null)
    fun reportScanProblem(p: ScanProblem?) { scanProblem.value = p }

    // ---- camera shutter (ring gesture → tap the system camera's shutter) ----
    // In camera mode the ring's motion sensor fires "take photo" on a shake OR a firm tap. This is a
    // momentary "about to shoot" mode (keeps the ring busy), so it isn't persisted across launches.
    var cameraGestureOn by mutableStateOf(false); private set

    fun setCameraGesture(on: Boolean) {
        if (on && ble.mac.isBlank()) { notify(RingBle.NO_RING); return }
        cameraGestureOn = on
        if (on) ble.enterCameraMode() else ble.exitCameraMode()
    }

    /** Fire a shutter tap after a short delay — used by the "Test" button once the camera is open. */
    fun testCameraShutter() {
        notify(RingFeedback.cameraTestSent(a11yConnected.value))
        viewModelScope.launch { delay(2500); CameraShutterService.instance?.triggerShutter() }
    }

    init {
        // Seed the HR-log interval the ring is re-armed with on connect from the saved setting.
        ble.logIntervalMin = lastInterval
        // When the ring reports a shake in camera mode, tap the foreground camera's shutter.
        ble.onCameraShutter = { CameraShutterService.instance?.triggerShutter() }
        viewModelScope.launch {
            // Only when it is new: a saved name stays, and "no ring" adds nothing.
            if (ble.mac.isNotBlank()) repo.rememberRingIfNew(ble.mac, "R04")
            // Keep on-phone exports aligned with DB migrations (for example the v4 source flag)
            // even before the next successful ring connection or manual measurement.
            repo.exportCsvs()
        }
        // Append live HR into the current workout and persist explicit app measurements.
        viewModelScope.launch {
            ble.liveHr.collect { v ->
                if (workoutActive.value && v != null) workoutSamples.value = workoutSamples.value + v
                if (v != null && v in 30..220 && (manualHr || workoutActive.value)) {
                    saveAppHr(v, minGapSeconds = 10)
                }
            }
        }
        // Keep our interval (auto-sync + passive-HR cadence) in step with what the ring actually reports.
        viewModelScope.launch {
            ble.interval.collect { info ->
                info?.takeIf { it.minutes in 1..255 && it.minutes != lastInterval }?.let {
                    lastInterval = it.minutes; ble.logIntervalMin = it.minutes
                    prefs.edit().putInt("last_interval", it.minutes).apply()
                }
            }
        }
        // The ring answers an action through its status text (and, for the clock, its clock state).
        viewModelScope.launch { ble.status.collect { tracker.onStatus(it) } }
        viewModelScope.launch { ble.clockSync.collect { tracker.onClock(it.state) } }
        // A sync needs the connection to itself, so pause the shared stream while one runs and
        // resume it right after.
        viewModelScope.launch { syncing.collect { reconcileStream() } }
        if (autoSyncEnabled) startAutoSync()
        startHrSampler()
        reconcileStream()
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        if (passiveHrEnabled) updateLoggingService()
    }

    fun updateAuto(b: Boolean) { autoReconnect = b; prefs.edit().putBoolean("auto_reconnect", b).apply() }

    fun setInterval(min: Int) {
        if (tracker.pending != null) { notify(RingFeedback.BUSY); return }
        lastInterval = min; prefs.edit().putInt("last_interval", min).apply()
        ringAction(RingAction.SET_INTERVAL) { ble.setInterval(min, autoReconnect) }
    }

    /** Reconnect, then immediately pull the latest data (a reconnect almost always means "catch me up"). */
    fun reconnect() = ringAction(RingAction.RECONNECT) { ble.reconnect(lastInterval.takeIf { it in 1..255 }) { sync() } }

    /** Escape hatch for a ring stuck at 0 min / OFF: reconnect, re-arm the interval, read it back. */
    fun resetMeasurement() = ringAction(RingAction.RESET) { ble.resetInterval(lastInterval.takeIf { it in 1..255 } ?: 5) }
    fun readInterval() = ringAction(RingAction.CHECK) { ble.readInterval() }
    fun readBattery() = ble.readBattery()
    fun checkAndSetTime() = ringAction(RingAction.CLOCK) { ble.checkAndSetTime() }

    fun sync() = ble.sync { result ->
        viewModelScope.launch {
            repo.persist(result)
            repo.exportCsvs()
            lastSync = System.currentTimeMillis(); prefs.edit().putLong("last_sync", lastSync).apply()
            if (hrAlertsEnabled) runHrAlerts(result)
        }
    }

    private suspend fun runHrAlerts(result: SyncResult) {
        val windows = repo.workoutsNow().map { it.startEpoch to it.endEpoch }
        val hr = result.samples.filter { it.metric == MetricType.HR }.map { it.epoch to it.value }
        val since = System.currentTimeMillis() / 1000 - 3 * 3600
        AlertEngine.detect(hr, windows, since, hrSpike)?.let { Notifier.show(getApplication(), it.title, it.text) }
    }

    /** Log an activity window with no live monitoring — shows in history and mutes HR alerts for it. */
    fun markActivity(type: ActivityType, minutes: Int) {
        val start = System.currentTimeMillis() / 1000
        viewModelScope.launch {
            repo.saveWorkout(WorkoutEntity(type = "${type.label} (manual)", startEpoch = start,
                endEpoch = start + minutes * 60L, avgHr = 0, maxHr = 0, minHr = 0, samples = 0))
        }
    }

    suspend fun exportCsvs() = repo.exportCsvs()

    fun samples(m: MetricType) = repo.samples(m)
    fun count(m: MetricType) = repo.count(m)
    fun sleep() = repo.sleep()
    fun sleepCount() = repo.sleepCount()
    fun rings() = repo.rings()
    fun workouts() = repo.workouts()

    fun setActiveRing(mac: String, name: String) {
        if (mac == ble.mac) return
        prefs.edit().putString("active_mac", mac).apply()
        ble.switchRing(mac)
        // The switch ended the old ring's live stream; start it again on the new one.
        streamOn = false
        reconcileStream()
        viewModelScope.launch { repo.rememberRing(mac, name) }
        notify(RingFeedback.ringSwitched())
    }

    fun renameRing(mac: String, name: String) {
        viewModelScope.launch { repo.rememberRing(mac, name); notify(RingFeedback.ringRenamed()) }
    }

    /** Forget a saved ring. Everything it measured stays; removing the one in use leaves no ring in use. */
    fun removeRing(mac: String) {
        if (mac == ble.mac) {
            // Blank, not absent: absent would bring back the build's RING_MAC on the next launch.
            prefs.edit().putString("active_mac", "").apply()
            ble.switchRing("")
            cameraGestureOn = false
            streamOn = false
        }
        viewModelScope.launch {
            repo.forgetRing(mac)
            repo.exportCsvs()
            notify(RingFeedback.ringRemoved())
        }
    }

    // ---- live HR (also used by resting-HR measurement, no workout) ----
    fun startLiveHr() {
        manualHr = true
        // A new explicit measurement saves its first valid value immediately instead of waiting
        // for the once-a-minute continuous-logging cadence.
        lastAppHrSavedEpoch = 0L
        reconcileStream()
        ble.liveHr.value?.takeIf { it in 30..220 }?.let { bpm ->
            viewModelScope.launch { saveAppHr(bpm, minGapSeconds = 0) }
        }
    }
    fun stopLiveHr() { manualHr = false; reconcileStream() }

    // ---- real-time workout ----
    fun startWorkout(type: ActivityType) {
        workoutType = type
        workoutSamples.value = emptyList()
        workoutStart.value = System.currentTimeMillis() / 1000
        workoutActive.value = true
        reconcileStream()
    }

    fun stopWorkout() {
        if (!workoutActive.value) { reconcileStream(); return }
        workoutActive.value = false
        reconcileStream()
        val s = workoutSamples.value
        if (s.isNotEmpty()) {
            val w = WorkoutEntity(
                type = workoutType.label,
                startEpoch = workoutStart.value,
                endEpoch = System.currentTimeMillis() / 1000,
                avgHr = s.average().toInt(), maxHr = s.max(), minHr = s.min(), samples = s.size,
                samplesCsv = s.joinToString(","),
            )
            viewModelScope.launch { repo.saveWorkout(w) }
        }
    }

    override fun onCleared() {
        // Reached only when the Activity is finishing (not on screen-off), so tear logging down.
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        ble.stopLiveHr()
        HrLoggingService.stop(getApplication())
    }

    // ---- scanning for other rings ----
    private val scanCb = object : ScanCallback() {
        override fun onScanResult(type: Int, result: ScanResult) {
            val name = result.scanRecord?.deviceName ?: result.device.name ?: return
            val mac = result.device.address
            val cur = scanResults.value
            if (cur.none { it.mac == mac }) scanResults.value = cur + ScannedRing(mac, name, result.rssi)
        }
    }

    @SuppressLint("MissingPermission")
    fun startScan() {
        scanProblem.value = null
        val adapter = (getApplication<Application>().getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        // No adapter, or Bluetooth switched off (then the scanner is null): the user has to turn it on.
        val scanner = if (adapter?.isEnabled == true) adapter.bluetoothLeScanner else null
        if (scanner == null) { scanProblem.value = ScanProblem.BLUETOOTH_OFF; return }
        scanResults.value = emptyList(); scanning.value = true
        try { scanner.startScan(scanCb) } catch (_: SecurityException) {
            // The permission was taken away between the check and the scan.
            scanning.value = false; scanProblem.value = ScanProblem.PERMISSION_DENIED; return
        } catch (_: Exception) {}
        viewModelScope.launch {
            kotlinx.coroutines.delay(9000)
            try { scanner.stopScan(scanCb) } catch (_: Exception) {}
            scanning.value = false
            if (scanResults.value.isEmpty()) scanProblem.value = ScanProblem.NO_RING
        }
    }
}
