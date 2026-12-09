"""
Ring bridge: lets the Halo app in the Android emulator reach a Colmi R0x ring through this PC.

The emulator has no real Bluetooth. The app's debug build can instead open a TCP connection to
this script (from the emulator the PC is 10.0.2.2). The script connects to the ring with bleak
and relays raw packets both ways. With --fake it answers with a simulated ring instead, so the
whole path can be tested with no hardware.

Frame format (both directions): [type u8][length u16 big-endian][payload]
    app -> bridge   0x01 CONNECT       payload: ring address (UTF-8, may be empty)
                    0x02 DISCONNECT    no payload
                    0x03 WRITE         payload: [channel][packet]
    bridge -> app   0x80 LINK_UP       no payload
                    0x81 READY         payload: [has_big_data 0|1]
                    0x82 DISCONNECTED  payload: reason (UTF-8)
                    0x83 NOTIFY        payload: [channel][packet]
                    0x84 ERROR         payload: reason (UTF-8)
    channel 1 = command service (16-byte packets), 2 = big-data service (SpO2, sleep)

Full description: docs/ring-bridge.md. Run it with run.ps1.
"""
import argparse
import asyncio
import datetime as dt
import random
import struct
import sys
import time

# --- protocol constants (shared with app/src/debug/.../BridgeFrames.kt) ---
CONNECT, DISCONNECT, WRITE = 0x01, 0x02, 0x03
LINK_UP, READY, DISCONNECTED, NOTIFY, ERROR = 0x80, 0x81, 0x82, 0x83, 0x84
CH_COMMAND, CH_BIG_DATA = 1, 2
DEFAULT_PORT = 7880

# --- ring GATT UUIDs (same as GattTransport.kt and the QRING ring.py tool) ---
UART_WRITE = "6e400002-b5a3-f393-e0a9-e50e24dcca9e"
UART_NOTIFY = "6e400003-b5a3-f393-e0a9-e50e24dcca9e"
V2_WRITE = "de5bf72a-d711-4e47-af26-65e3012a5dc7"
V2_NOTIFY = "de5bf729-d711-4e47-af26-65e3012a5dc7"

# Device Information service (read only): logged once per bridge run.
DEVICE_INFO = {
    "manufacturer": "00002a29-0000-1000-8000-00805f9b34fb",
    "model": "00002a24-0000-1000-8000-00805f9b34fb",
    "hardware": "00002a27-0000-1000-8000-00805f9b34fb",
    "firmware": "00002a26-0000-1000-8000-00805f9b34fb",
    "software": "00002a28-0000-1000-8000-00805f9b34fb",
}

VERBOSE = False
# Scan results kept for this bridge run, so a reconnect does not wait for a new scan.
_found_devices = {}
_device_info_logged = False


def log(msg):
    print(f"{dt.datetime.now():%H:%M:%S} {msg}", flush=True)


def hexs(b):
    return " ".join(f"{x:02x}" for x in b)


def frame(ftype, payload=b""):
    return struct.pack(">BH", ftype, len(payload)) + bytes(payload)


async def read_frame(reader):
    """Return (type, payload), or None when the app closed the connection."""
    try:
        head = await reader.readexactly(3)
    except asyncio.IncompleteReadError:
        return None
    ftype, length = struct.unpack(">BH", head)
    payload = await reader.readexactly(length) if length else b""
    return ftype, payload


# ===================================================================================
# Real ring over bleak
# ===================================================================================

class BleRing:
    """One BLE connection to the ring. send(type, payload) pushes frames to the app."""

    def __init__(self, target, by_name, send, on_drop, hold=False):
        self.target, self.by_name, self.send, self.on_drop = target, by_name, send, on_drop
        self.hold = hold
        self.client = None
        self.v2_response = False
        self.has_v2 = False
        self.closing = False

    @property
    def connected(self):
        return self.client is not None and self.client.is_connected

    def attach(self, send, on_drop):
        """Hand a held link to a new app connection."""
        self.send, self.on_drop = send, on_drop

    async def open(self):
        from bleak import BleakClient, BleakScanner

        if self.connected:  # --hold: the link from an earlier app session is still up
            log("Reusing the held ring link")
            self.send(LINK_UP)
            self.send(READY, bytes([1 if self.has_v2 else 0]))
            return

        dev = _found_devices.get(self.target)
        if dev is None:
            log(f"Looking for ring {self.target} ...")
            if self.by_name:
                dev = await BleakScanner.find_device_by_name(self.target, timeout=8.0)
            else:
                dev = await BleakScanner.find_device_by_address(self.target, timeout=8.0)
            if dev is None and self.by_name:
                raise RuntimeError(f"ring '{self.target}' not found. Wake it and disconnect the phone.")
            if dev is not None:
                _found_devices[self.target] = dev
        self.client = BleakClient(dev or self.target, disconnected_callback=self._dropped)
        await self.client.connect(timeout=10.0)
        log(f"BLE connected to {self.client.address}")
        self.send(LINK_UP)

        await self.client.start_notify(UART_NOTIFY, lambda _c, d: self._notify(CH_COMMAND, d))
        has_v2 = False
        v2 = self.client.services.get_characteristic(V2_WRITE)
        if v2 is not None and self.client.services.get_characteristic(V2_NOTIFY) is not None:
            await self.client.start_notify(V2_NOTIFY, lambda _c, d: self._notify(CH_BIG_DATA, d))
            self.v2_response = "write-without-response" not in v2.properties
            has_v2 = True
        self.has_v2 = has_v2
        self.send(READY, bytes([1 if has_v2 else 0]))
        log(f"Ring ready (big-data service: {'yes' if has_v2 else 'no'})")
        global _device_info_logged
        if not _device_info_logged:
            _device_info_logged = True
            await self._log_device_info()

    async def _log_device_info(self):
        """Read the standard Device Information strings. Read only; the ring's settings stay as they are."""
        parts = []
        for label, uuid in DEVICE_INFO.items():
            if self.client.services.get_characteristic(uuid) is None:
                continue
            try:
                raw = await self.client.read_gatt_char(uuid)
                parts.append(f"{label}={bytes(raw).decode('utf-8', 'replace').strip(chr(0)).strip()}")
            except Exception as e:  # noqa: BLE001 - informational only
                parts.append(f"{label}=<{e}>")
        log("Device info: " + (", ".join(parts) if parts else "no Device Information service"))

    def _notify(self, ch, data):
        if VERBOSE:
            log(f"  ring -> app  ch{ch} {hexs(data)}")
        self.send(NOTIFY, bytes([ch]) + bytes(data))

    def _dropped(self, _client):
        if not self.closing:
            log("Ring dropped the BLE link")
            self.on_drop("ring disconnected")

    async def write(self, ch, data):
        if VERBOSE:
            log(f"  app -> ring  ch{ch} {hexs(data)}")
        if ch == CH_BIG_DATA:
            await self.client.write_gatt_char(V2_WRITE, data, response=self.v2_response)
        else:
            await self.client.write_gatt_char(UART_WRITE, data, response=False)

    async def close(self):
        if self.hold and self.connected:
            self.attach(lambda *_a: None, lambda _r: None)
            log("App gone; keeping the ring link (--hold)")
            return
        self.closing = True
        if self.client is not None and self.client.is_connected:
            await self.client.disconnect()
            log("BLE link closed")


# ===================================================================================
# Simulated ring (--fake). Mirrors app/src/debug/.../FakeRing.kt.
# ===================================================================================

def packet(head):
    """16-byte command packet with checksum = sum(bytes 0..14) & 0xff (modulo 256, not 255)."""
    p = bytearray(16)
    p[: len(head)] = bytes(head)
    p[15] = sum(p[:15]) & 0xFF
    return bytes(p)


def bcd(v):
    return ((v // 10) << 4) | (v % 10)


def midnight(days_ago):
    """Unix seconds at local midnight, days_ago days back."""
    d = dt.date.today() - dt.timedelta(days=days_ago)
    return int(dt.datetime(d.year, d.month, d.day).timestamp())


def local_wall(epoch):
    """The ring's timezone-less clock: local wall time written as if it were UTC."""
    off = dt.datetime.fromtimestamp(epoch).astimezone().utcoffset()
    return epoch + int(off.total_seconds())


def noise(ts, salt, mod):
    return random.Random(ts * 7919 + salt).randrange(mod)


def hour_of(ts):
    return dt.datetime.fromtimestamp(ts).hour


def asleep(hour):
    return hour < 7 or hour == 23


def hr_at(hour, ts):
    return 54 + noise(ts, 1, 8) if asleep(hour) else 66 + noise(ts, 2, 22)


SLEEP_STAGES = [(2, 40), (3, 55), (2, 35), (4, 25), (2, 45), (3, 40), (5, 5),
                (2, 50), (4, 30), (2, 35), (3, 20), (4, 30), (2, 30)]


class FakeRing:
    """Answers the commands the app sends, with plausible data built from the time of day."""

    def __init__(self, send):
        self.send = send
        self.battery = 82
        self.hr_enabled, self.hr_minutes = 1, 5
        self.live_on, self.live_polls = False, 0
        self.bad_checksums = 0

    async def open(self):
        log("Fake ring: connecting")
        await asyncio.sleep(0.15)
        self.send(LINK_UP)
        await asyncio.sleep(0.15)
        self.send(READY, b"\x01")
        log("Fake ring ready")

    async def close(self):
        self.live_on = False
        log("Fake ring: disconnected")

    async def write(self, ch, data):
        if VERBOSE:
            log(f"  app -> fake  ch{ch} {hexs(data)}")
        replies = self._big_data(data) if ch == CH_BIG_DATA else self._command(data)
        for rch, rdata in replies:
            if VERBOSE:
                log(f"  fake -> app  ch{rch} {hexs(rdata)}")
            self.send(NOTIFY, bytes([rch]) + rdata)
            await asyncio.sleep(0.005)

    def _cmd(self, *head):
        return (CH_COMMAND, packet(head))

    def _command(self, p):
        if len(p) != 16 or packet(p[:15]) != bytes(p):
            self.bad_checksums += 1
            log(f"Fake ring: dropped packet with a bad checksum: {hexs(p)}")
            return []
        cmd, sub = p[0], p[1]
        if cmd == 0x01:
            return [self._cmd(0x01)]
        if cmd == 0x02:
            return {4: [self._cmd(0x02, 1)], 6: [self._cmd(0x02, 3)]}.get(sub, [])
        if cmd == 0x03:
            return [self._cmd(0x03, self.battery, 0)]
        if cmd == 0x15:
            return self._hr_history(struct.unpack("<I", bytes(p[1:5]))[0])
        if cmd == 0x16:
            if sub == 2:
                self.hr_enabled, self.hr_minutes = p[2], p[3]
            return [self._cmd(0x16, sub, 1 if self.hr_enabled == 1 else 2, self.hr_minutes)]
        if cmd == 0x1E:
            if not self.live_on:
                return []
            self.live_polls += 1
            bpm = 0xEE if self.live_polls <= 2 else 66 + noise(int(time.time()) // 3, 7, 9)
            return [self._cmd(0x1E, bpm)]
        if cmd == 0x37:
            return self._half_hour(0x37, 0, lambda ts, h: 10 + noise(ts, 5, 15) if asleep(h) else 20 + noise(ts, 5, 45))
        if cmd == 0x39:
            return self._half_hour(0x39, sub, lambda ts, h: 35 + noise(ts, 6, 40))
        if cmd == 0x43:
            return self._steps(sub)
        if cmd == 0x69:
            self.live_on, self.live_polls = True, 0
            return [self._cmd(0x69, 1, 0, 0)]
        if cmd == 0x6A:
            self.live_on = False
            return []
        return []

    def _hr_history(self, wire_day):
        # The wire value is the requested local midnight written as UTC, so it names the date
        # even if this PC and the emulator use different time zones.
        wall_now = local_wall(int(time.time()))
        if wire_day % 86400 != 0 or not (wall_now - 7 * 86400 < wire_day <= wall_now):
            return [self._cmd(0x15, 0xFF)]
        slots = [hr_at(i * 300 // 3600, wire_day + i * 300) if wire_day + i * 300 <= wall_now else 0
                 for i in range(288)]
        data_packets = 1 + (len(slots) - 9 + 12) // 13
        out = [self._cmd(0x15, 0, data_packets + 1, 5)]
        out.append((CH_COMMAND, packet(bytes([0x15, 1]) + struct.pack("<I", wire_day) + bytes(slots[:9]))))
        i = 9
        for n in range(2, data_packets + 1):
            chunk = slots[i:i + 13] + [0] * max(0, i + 13 - len(slots))
            out.append((CH_COMMAND, packet(bytes([0x15, n]) + bytes(chunk))))
            i += 13
        return out

    def _steps(self, days_ago):
        start, now = midnight(days_ago), int(time.time())
        buckets = []
        for q in range(96):
            ts = start + q * 900
            if ts <= now and 7 <= hour_of(ts) <= 21:
                buckets.append((q, 20 + noise(ts, 3, 350)))
        if not buckets:
            return [self._cmd(0x43, 0xFF)]
        d = dt.date.fromtimestamp(start)
        out = [self._cmd(0x43, 0xF0, len(buckets))]
        for idx, (q, steps) in enumerate(buckets):
            cal, dist = steps // 20, steps * 7 // 10
            out.append((CH_COMMAND, packet([0x43, bcd(d.year % 100), bcd(d.month), bcd(d.day), q, idx,
                                            len(buckets)]
                                           + list(struct.pack("<HHH", cal, steps, dist)))))
        return out

    def _half_hour(self, cmd, days_ago, value_at):
        """Stress (0x37) and HRV (0x39): header, then 12 + 13 + 13 + 13 half-hour values."""
        if days_ago > 2:
            return [self._cmd(cmd, 0xFF)]
        start, now = midnight(days_ago), int(time.time())

        def v(slot):
            ts = start + slot * 1800
            return value_at(ts, hour_of(ts)) if slot < 48 and ts <= now else 0

        out = [self._cmd(cmd, 0, 4, 30)]
        out.append((CH_COMMAND, packet([cmd, 1, 30] + [v(k) for k in range(12)])))
        for n in range(2, 5):
            out.append((CH_COMMAND, packet([cmd, n] + [v(12 + (n - 2) * 13 + k) for k in range(13)])))
        return out

    def _big_data(self, p):
        if len(p) < 2 or p[0] != 0xBC:
            return []
        if p[1] == 0x2A:
            payload = self._spo2()
        elif p[1] == 0x27:
            payload = self._sleep()
        else:
            return []
        msg = bytes([0xBC, p[1]]) + struct.pack("<H", len(payload)) + b"\x00\x00" + payload
        # Split like a 23-byte BLE MTU does, so the app's reassembly gets exercised.
        return [(CH_BIG_DATA, msg[i:i + 20]) for i in range(0, len(msg), 20)]

    def _spo2(self):
        now, out = int(time.time()), bytearray()
        for days_ago in (2, 1, 0):  # oldest first; the app stops after day 0
            out.append(days_ago)
            for hour in range(24):
                ts = midnight(days_ago) + hour * 3600
                v = 95 + noise(ts, 4, 4) if ts <= now else 0
                out += bytes([v - 1, v + 1]) if v else b"\x00\x00"
        return bytes(out)

    def _sleep(self):
        woke_today = time.time() >= midnight(0) + 7 * 3600
        nights = [1, 0] if woke_today else [1]
        out = bytearray([len(nights)])
        start = 23 * 60 + 10
        end = (start + sum(m for _, m in SLEEP_STAGES)) % 1440
        for days_ago in nights:
            out += bytes([days_ago, 4 + 2 * len(SLEEP_STAGES)]) + struct.pack("<HH", start, end)
            for stage, mins in SLEEP_STAGES:
                out += bytes([stage, mins])
        return bytes(out)


# ===================================================================================
# TCP server: one app at a time (the ring accepts only one central anyway)
# ===================================================================================

class Bridge:
    def __init__(self, args):
        self.args = args
        self.busy = False
        self.held = None  # BleRing kept connected between app sessions with --hold

    async def handle(self, reader, writer):
        peer = writer.get_extra_info("peername")
        if self.busy:
            log(f"Refusing {peer}: another app is already connected")
            writer.write(frame(ERROR, b"bridge busy: another app is connected"))
            await writer.drain()
            writer.close()
            return
        self.busy = True
        log(f"App connected from {peer}")
        ring = None
        done = asyncio.Event()

        def send(ftype, payload=b""):
            if not writer.is_closing():
                writer.write(frame(ftype, payload))

        def on_drop(reason):
            send(DISCONNECTED, reason.encode())
            done.set()
            writer.close()

        try:
            while not done.is_set():
                f = await read_frame(reader)
                if f is None:
                    log("App closed the connection")
                    break
                ftype, payload = f
                if ftype == CONNECT:
                    hint = payload.decode("utf-8", "replace").strip()
                    ring = self._make_ring(hint, send, on_drop)
                    if ring is None:
                        send(ERROR, b"no ring address: pass --address or --name to the bridge")
                        break
                    try:
                        await ring.open()
                    except Exception as e:  # noqa: BLE001 - report any BLE failure to the app
                        log(f"Could not connect to the ring: {e}")
                        send(ERROR, str(e).encode()[:500])
                        break
                elif ftype == WRITE and ring is not None and len(payload) > 1:
                    try:
                        await ring.write(payload[0], payload[1:])
                    except Exception as e:  # noqa: BLE001
                        log(f"Write failed: {e}")
                        send(DISCONNECTED, f"write failed: {e}".encode()[:500])
                        break
                elif ftype == DISCONNECT:
                    log("App asked to disconnect")
                    break
                await writer.drain()
        except (ConnectionError, asyncio.IncompleteReadError) as e:
            log(f"App link lost: {e}")
        finally:
            if ring is not None:
                try:
                    await ring.close()
                except Exception as e:  # noqa: BLE001
                    log(f"Ring close failed: {e}")
            if not writer.is_closing():
                writer.close()
            self.busy = False
            log("Waiting for the app")

    def _make_ring(self, hint, send, on_drop):
        if self.args.fake:
            return FakeRing(send)
        hold = getattr(self.args, "hold", False)
        if hold and self.held is not None and self.held.connected:
            self.held.attach(send, on_drop)
            return self.held
        if self.args.name:
            ring = BleRing(self.args.name, True, send, on_drop, hold)
        else:
            target = self.args.address or hint
            if not target or target == "00:00:00:00:00:00":
                return None
            ring = BleRing(target, False, send, on_drop, hold)
        if hold:
            self.held = ring
        return ring


async def wait_for_ring(target, by_name, seconds):
    """Scan up to `seconds` before serving. Some rings advertise only briefly (for example right
    after leaving the charger), so catch that moment and keep the device for later connects."""
    from bleak import BleakScanner

    want = target if by_name else target.upper()
    found = asyncio.Event()

    def seen(dev, adv):
        name = adv.local_name or dev.name or ""
        if (by_name and name == want) or (not by_name and dev.address.upper() == want):
            if target not in _found_devices:
                _found_devices[target] = dev
                log(f"Found {name or '(no name)'} at {dev.address}, RSSI {adv.rssi}")
            found.set()

    log(f"Waiting up to {seconds} s for {target} to advertise. Take the ring off its charger now.")
    async with BleakScanner(seen, scanning_mode="active"):
        try:
            await asyncio.wait_for(found.wait(), seconds)
        except asyncio.TimeoutError:
            log(f"{target} did not advertise within {seconds} s. The bridge still serves; the app's connect will scan again.")


async def serve(args):
    bridge = Bridge(args)
    if args.wait and not args.fake and (args.name or args.address):
        await wait_for_ring(args.name or args.address, bool(args.name), args.wait)
    server = await asyncio.start_server(bridge.handle, args.bind, args.port)
    mode = "FAKE ring" if args.fake else (args.name or args.address or "address sent by the app")
    log(f"Ring bridge on {args.bind}:{args.port} -> {mode}")
    log("Emulator: the app reaches this PC at 10.0.2.2. Press Ctrl+C to stop.")
    async with server:
        await server.serve_forever()


def main(argv=None):
    global VERBOSE
    ap = argparse.ArgumentParser(description="Relay the Halo app in the emulator to a Colmi ring over this PC's Bluetooth")
    who = ap.add_mutually_exclusive_group()
    who.add_argument("--fake", action="store_true", help="serve a simulated ring (no Bluetooth needed)")
    who.add_argument("--address", help="ring BLE address, for example AA:BB:CC:DD:EE:FF")
    who.add_argument("--name", help="ring BLE name, for example R04_XXXX")
    ap.add_argument("--port", type=int, default=DEFAULT_PORT, help=f"TCP port (default {DEFAULT_PORT})")
    ap.add_argument("--bind", default="127.0.0.1",
                    help="address to listen on (default 127.0.0.1, which the emulator reaches as 10.0.2.2)")
    ap.add_argument("--wait", type=int, default=0, metavar="SECONDS",
                    help="scan up to SECONDS at start-up and remember the ring (for rings that advertise only briefly)")
    ap.add_argument("--hold", action="store_true",
                    help="keep the ring connected when the app disconnects, so the next app session reuses it")
    ap.add_argument("-v", "--verbose", action="store_true", help="log every packet in hex")
    args = ap.parse_args(argv)
    VERBOSE = args.verbose
    try:
        asyncio.run(serve(args))
    except KeyboardInterrupt:
        log("Stopped")
    return 0


if __name__ == "__main__":
    sys.exit(main())
