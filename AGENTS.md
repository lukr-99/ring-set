# AGENTS.md — how to pull the ring's data off the phone

Instructions for an automated agent (or a human) to export the data that the
**Halo** app has synced from the ring, and copy it to the computer.

## What/where
- The app reads the ring's stored logs over BLE and writes/merges them into CSVs in its
  private files dir on the phone: `/data/data/com.krejci.halo/files/`.
  - `ring_hr.csv` — `timestamp,epoch_s,bpm,source`
  - `ring_steps.csv` — `timestamp,epoch_s,steps,source` (15-min buckets)
  - `ring_spo2.csv` — `timestamp,epoch_s,spo2,source` (hourly %)
  - `ring_sleep.csv` — `timestamp,epoch_s,stage,stage_label,duration_min`
  - `ring_stress.csv` — `timestamp,epoch_s,stress,source` (30-min)
  - `ring_hrv.csv` — `timestamp,epoch_s,hrv_ms,source`
- `source` is `ring` for synced device history and `app` for phone-clocked live HR.
  Ring syncs never overwrite an existing app-origin sample.
- `timestamp` is local ISO-8601, `epoch_s` is Unix seconds.
- Each sync **merges** into the existing CSVs keyed by timestamp, so history accumulates
  across syncs even beyond the ring's small rolling buffer.

## Prerequisites
1. Phone connected over USB with **USB debugging** authorized (`adb devices` shows `device`).
2. The app installed as a **debug** build (it is, from this repo) — this is what lets
   `adb run-as` read the app's private files without root.
3. In the app, tap **"Sync now"** on the Home ring card first so the CSVs are up to date.

## Pull it (recommended)
```powershell
.\pull-data.ps1                          # -> %USERPROFILE%\Desktop\ring-data\ring_hr.csv
.\pull-data.ps1 -Dest D:\health\ring     # custom destination folder
```

## Manual equivalent
```bash
adb exec-out run-as com.krejci.halo ls files
adb exec-out run-as com.krejci.halo cat files/ring_hr.csv > ring_hr.csv
```
(`run-as` reads relative to the app's data dir, so the path is `files/ring_hr.csv`.)

## Alternative: in-app Share
Tap **Export & share** in Settings → Your data to send every `ring_*.csv` via the Android share
sheet (Drive, email, Files, etc.) — useful when the phone isn't tethered to this PC.

## Notes / gotchas
- `run-as` only works because this is a **debug** build. A release-signed build would
  need the in-app Share or a `MediaStore`/public-Downloads export instead.
- All six metrics (HR, steps, SpO2, sleep, stress, HRV) sync in one "Sync data" pass.
  `pull-data.ps1` copies every `*.csv` in the app's files dir automatically.
- A green ring LED does not prove that HR history reached the phone. If live HR works but
  `source=ring` rows are missing, inspect `RingHrHistory` in logcat. History commands require a
  modulo-256 checksum and a timezone-less local-wall epoch, and this firmware returns five-minute
  HR slots. See [docs/RING_PROTOCOL.md](docs/RING_PROTOCOL.md).

## Emulator testing

- The emulator has no real Bluetooth. Debug builds can use a fake ring or the PC ring bridge
  (`tools/ring-bridge`): launch with `--es ring_transport fake|bridge|ble`. See
  [docs/ring-bridge.md](docs/ring-bridge.md).
- Always pass `-s emulator-5554` (or the emulator's serial) to adb when the phone is plugged in too.
- The ring accepts only one central: disconnect it from the phone before using the real-ring bridge.

## Pitfalls

- `docs/pitfalls.md` lists mistakes this repository already made. When something fails in a way you
  did not expect, search it and CodePrint's `docs/pitfalls/` for the error text before debugging.
  CodePrint usually sits beside this repository; find it by name if it does not.
- When a bug took longer to find than to fix, came back, or came from a tool trap, add an entry in
  the same commit as the fix.
- If it could hit another repository, report it as a `pitfall` item on the CodePrint project in
  GoalMaker. Do not edit CodePrint from this repository.
- Before `installDebug` on a phone, read the install-signing pitfall: uninstalling wipes the health
  history.

## Tracking

- This repository's board is its GoalMaker project QRingSet (key RS): `find_project` with this
  folder.
- Move an item to Doing when you start it. Put bugs and ideas you find but do not fix on the board.
- A pull request lists its items as `GoalMaker: <item id>` lines. Items reach Done only when the work
  is merged to `main`.
- Coordinator notes and who works on what: `docs/agents/knowledge/conductor.md`.

## CI with Kiln

GitHub Actions minutes for private repositories are used up, so this repository has no
`.github/workflows`. CI runs locally through Kiln (needs Docker Desktop):

```powershell
& "$env:LOCALAPPDATA\Programs\Kiln\kiln.exe" run .kiln/workflows/ci.yml --repo .
```

It builds the debug APK, runs `testDebugUnitTest` and runs lint. Quote the Kiln run id in the pull
request. See [CONTRIBUTING.md](CONTRIBUTING.md) for the commands without Docker.
