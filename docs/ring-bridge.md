# Ring bridge: run the app in the emulator

The Android emulator has no real Bluetooth. Debug builds of Halo can reach the ring in two other
ways:

- **Fake ring**: a simulated ring inside the app. No hardware, no PC tool.
- **PC bridge**: the app talks TCP to `tools/ring-bridge/bridge.py` on this PC. The bridge talks
  to the real ring over the PC's Bluetooth, or serves a simulated ring with `--fake`.

Release builds always use real BLE. None of this code ships in them.

```
 emulator                          this PC                         ring
┌──────────────┐  TCP 10.0.2.2:7880 ┌───────────────┐   BLE (bleak)  ┌──────────┐
│ Halo (debug) │◀──────────────────▶│  bridge.py    │◀──────────────▶│ R04_EBDF │
│ RingBle      │   frames below     │  or --fake    │                └──────────┘
└──────────────┘                    └───────────────┘
```

## How the app is split

`RingBle` keeps the protocol and the sync state machine. It moves bytes through a
`RingTransport` (`app/src/main/java/com/krejci/halo/ble/RingTransport.kt`):

| Transport | Source set | Used for |
|---|---|---|
| `GattTransport` | main | Real BLE. The default on every build. |
| `FakeRingTransport` + `FakeRing` | debug | Simulated ring in the app and in JVM unit tests. |
| `TcpBridgeTransport` | debug | The PC bridge. |

`DebugTransports` picks the link. The release source set has a stub that always returns real BLE.

## Pick the link in the app

**Ring tab:** debug builds show a "Developer: ring link" card with Bluetooth, Fake ring and PC
bridge. The choice is saved.

**Launch extras** (adb and Maestro). `-S` stops the app first, so the new link is used:

```powershell
adb -s emulator-5554 shell am start -S -n com.krejci.halo/.MainActivity --es ring_transport fake
```

```powershell
adb -s emulator-5554 shell am start -S -n com.krejci.halo/.MainActivity --es ring_transport bridge --es bridge_host 10.0.2.2 --ei bridge_port 7880
```

```powershell
adb -s emulator-5554 shell am start -S -n com.krejci.halo/.MainActivity --es ring_transport ble
```

| Extra | Values | Default |
|---|---|---|
| `ring_transport` | `ble`, `fake`, `bridge` | `ble` |
| `bridge_host` | host name or IP | `10.0.2.2` (the PC, seen from the emulator) |
| `bridge_port` | 1 to 65535 | `7880` |

With `adb reverse tcp:7880 tcp:7880` you can use `--es bridge_host 127.0.0.1` instead. That also
works on a real phone over USB.

Always pass `-s emulator-5554` (or your emulator's serial) when a phone is plugged in too.

## Run the bridge

`tools/ring-bridge/run.ps1` creates its own venv on the first run (Python 3.10 or newer, installs
bleak) and passes all arguments to `bridge.py`.

```powershell
.\tools\ring-bridge\run.ps1 --fake
```

```powershell
.\tools\ring-bridge\run.ps1 --name R04_EBDF
```

```powershell
.\tools\ring-bridge\run.ps1 --address 3D:DA:3F:AC:1D:CF -v
```

```powershell
.\tools\ring-bridge\run.ps1 --test
```

| Option | Meaning |
|---|---|
| `--fake` | Serve a simulated ring. No Bluetooth needed. |
| `--name NAME` | Find the ring by its BLE name, for example `R04_EBDF` (the new ring). |
| `--address ADDR` | Connect by address, for example `3D:DA:3F:AC:1D:CF` (the old ring `R04_1DCF`). |
| (none of the three) | Use the address the app sends, that is the app's active ring. |
| `--port N` | TCP port, default 7880. |
| `--bind ADDR` | Listen address, default `127.0.0.1`. The emulator reaches it as 10.0.2.2. |
| `-v` | Log every packet in hex. |
| `--test` (run.ps1 only) | Run the bridge self-test in fake mode. |

Typical session:

1. Start the emulator.
2. Run the bridge (`--fake` first, to check the path).
3. Install the debug build on the emulator and launch it with `ring_transport bridge`.
4. In the app, open **Data** and tap **Sync now**. The bridge log shows the app connecting.

## Limits

- **The ring accepts only one central.** Disconnect it from the phone first: close Halo and the
  QRing app on the phone, or turn the phone's Bluetooth off. Otherwise the bridge cannot find or
  connect to the ring.
- The bridge serves **one app at a time**. A second connection gets an `ERROR` frame ("bridge
  busy") and is closed.
- The bridge connects to the ring when the app connects and drops the ring when the app
  disconnects, like the phone does. The app gives up after 12 seconds, so a ring that is asleep
  or far away shows "Couldn't reach the ring". Wake the ring and try again.
- The link is plain TCP with no login. The bridge listens on `127.0.0.1` only by default. Do not
  bind it to a public address.
- Camera-shutter gestures and other notifications pass through unchanged, but only what the app
  already handles shows up.

## Frame format

Both directions use the same frame:

```
[type: 1 byte][length: 2 bytes, big-endian][payload: length bytes]
```

| Type | Direction | Name | Payload |
|---|---|---|---|
| `0x01` | app to bridge | CONNECT | Ring address as UTF-8. May be empty. |
| `0x02` | app to bridge | DISCONNECT | None. The bridge drops the ring and closes. |
| `0x03` | app to bridge | WRITE | `[channel][packet]` |
| `0x80` | bridge to app | LINK_UP | None. Ring link is up, notifications not ready yet. |
| `0x81` | bridge to app | READY | `[has_big_data]`, 1 or 0. Writes are accepted from now on. |
| `0x82` | bridge to app | DISCONNECTED | Reason as UTF-8. The bridge closes the socket after it. |
| `0x83` | bridge to app | NOTIFY | `[channel][packet]` |
| `0x84` | bridge to app | ERROR | Reason as UTF-8. Set-up failed (ring not found, bridge busy). |

Channel `1` is the command service (16-byte packets, write `6e400002-...`, notify `6e400003-...`).
Channel `2` is the big-data service for SpO2 and sleep (write `de5bf72a-...`, notify
`de5bf729-...`). Packets are the raw ring bytes, unchanged; see [RING_PROTOCOL.md](RING_PROTOCOL.md).

There are no special frames for battery, time or live HR: those are normal ring packets inside
WRITE and NOTIFY. One TCP connection is one ring connection. If the socket drops, the app treats
it as a ring disconnect.

The Kotlin side is `app/src/debug/java/com/krejci/halo/ble/debug/BridgeFrames.kt`; the Python
side is at the top of `tools/ring-bridge/bridge.py`. Keep them in step.

## The simulated ring

`FakeRing.kt` (app) and the `FakeRing` class in `bridge.py` answer the same commands:

| Command | Answer |
|---|---|
| `0x01` set time | Acknowledgement |
| `0x03` battery | 82 %, not charging |
| `0x15` HR history | 5-minute slots for the requested day, up to now. Lower values from 23:00 to 07:00. |
| `0x16` HR log setting | Read and set (enabled, interval) |
| `0x37` stress, `0x39` HRV | Half-hour values (HRV for 3 days) |
| `0x43` steps | 15-minute buckets from 07:00 to 22:00 |
| `0x69`, `0x1E`, `0x6A` live HR | Two warm-up polls, then about 66 to 74 bpm |
| `0x02` camera | Enter and finish acknowledgements |
| `0xBC 0x2A` SpO2 (big data) | Hourly values for 3 days, sent in 20-byte chunks |
| `0xBC 0x27` sleep (big data) | Two nights from 23:10, 7 h 20 min of light, deep, REM and awake |

Values come from the timestamp, so repeated syncs return the same data. Command packets with a
wrong checksum are dropped, like the real ring does. The app-side fake builds every reply with
`RingProtocol`, so the unit tests also check the codec.

## Tests

- `app/src/testDebug/.../RingBleFakeRingTest.kt`: full syncs, clock, battery, interval, live HR,
  dropped link and a transport swap, all on a virtual clock.
- `app/src/testDebug/.../TcpBridgeTransportTest.kt`: a full sync over a real TCP socket against
  a small in-test bridge, plus frame encoding.
- `tools/ring-bridge/test_bridge.py`: the Python bridge in fake mode (`run.ps1 --test`).

```powershell
.\gradlew.bat testDebugUnitTest
```
