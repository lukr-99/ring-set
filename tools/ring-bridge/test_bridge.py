"""Self-test for bridge.py --fake. Run: python -m unittest test_bridge (no Bluetooth needed)."""
import argparse
import asyncio
import struct
import time
import unittest

import bridge as b


async def expect(reader, ftype, timeout=3.0):
    f = await asyncio.wait_for(b.read_frame(reader), timeout)
    assert f is not None, "bridge closed the connection"
    assert f[0] == ftype, f"expected frame 0x{ftype:02x}, got 0x{f[0]:02x} {f[1].hex()}"
    return f[1]


class FakeBridgeTest(unittest.TestCase):

    def run_async(self, coro):
        return asyncio.run(asyncio.wait_for(coro, 20))

    def test_session(self):
        async def go():
            args = argparse.Namespace(fake=True, name=None, address=None)
            server = await asyncio.start_server(b.Bridge(args).handle, "127.0.0.1", 0)
            port = server.sockets[0].getsockname()[1]
            reader, writer = await asyncio.open_connection("127.0.0.1", port)

            def send(ftype, payload=b""):
                writer.write(b.frame(ftype, payload))

            send(b.CONNECT, b"AA:BB:CC:DD:EE:FF")
            await expect(reader, b.LINK_UP)
            self.assertEqual(await expect(reader, b.READY), b"\x01")

            # Battery: a valid packet gets an answer built with the same checksum rule.
            send(b.WRITE, bytes([b.CH_COMMAND]) + b.packet([0x03]))
            reply = await expect(reader, b.NOTIFY)
            self.assertEqual(reply[0], b.CH_COMMAND)
            self.assertEqual(reply[1:], b.packet([0x03, 82, 0]))

            # A bad checksum is dropped like the real ring does; the next good packet still works.
            bad = bytearray(b.packet([0x03]))
            bad[15] ^= 0xFF
            send(b.WRITE, bytes([b.CH_COMMAND]) + bytes(bad))
            send(b.WRITE, bytes([b.CH_COMMAND]) + b.packet([0x16, 0x01]))
            reply = await expect(reader, b.NOTIFY)
            self.assertEqual(reply[1:5], bytes([0x16, 0x01, 0x01, 0x05]))

            # HR history for yesterday: header says 24 packets, then 23 data packets follow.
            wire = b.local_wall(b.midnight(1))
            send(b.WRITE, bytes([b.CH_COMMAND]) + b.packet(bytes([0x15]) + struct.pack("<I", wire)))
            head = await expect(reader, b.NOTIFY)
            self.assertEqual(head[1:5], bytes([0x15, 0, 24, 5]))
            first = await expect(reader, b.NOTIFY)
            self.assertEqual(first[3:7], struct.pack("<I", wire))
            for _ in range(22):
                await expect(reader, b.NOTIFY)

            # SpO2 over the big-data channel arrives in 20-byte chunks that add up to one message.
            send(b.WRITE, bytes([b.CH_BIG_DATA, 0xBC, 0x2A, 0x01, 0x00, 0xFF, 0x00, 0xFF]))
            buf = b""
            while len(buf) < 6 or len(buf) < 6 + struct.unpack("<H", buf[2:4])[0]:
                chunk = await expect(reader, b.NOTIFY)
                self.assertEqual(chunk[0], b.CH_BIG_DATA)
                self.assertLessEqual(len(chunk) - 1, 20)
                buf += chunk[1:]
            self.assertEqual(buf[:2], bytes([0xBC, 0x2A]))
            self.assertEqual(struct.unpack("<H", buf[2:4])[0], 3 * 49)

            send(b.DISCONNECT)
            await writer.drain()
            self.assertIsNone(await asyncio.wait_for(b.read_frame(reader), 3))
            writer.close()
            server.close()
            await server.wait_closed()

        self.run_async(go())

    def test_second_app_is_refused(self):
        async def go():
            args = argparse.Namespace(fake=True, name=None, address=None)
            server = await asyncio.start_server(b.Bridge(args).handle, "127.0.0.1", 0)
            port = server.sockets[0].getsockname()[1]
            r1, w1 = await asyncio.open_connection("127.0.0.1", port)
            w1.write(b.frame(b.CONNECT))
            await expect(r1, b.LINK_UP)
            r2, w2 = await asyncio.open_connection("127.0.0.1", port)
            self.assertIn(b"busy", await expect(r2, b.ERROR))
            for w in (w1, w2):
                w.close()
            server.close()
            await server.wait_closed()

        self.run_async(go())

    def test_local_wall_names_the_local_date(self):
        m = b.midnight(0)
        self.assertEqual(b.local_wall(m) % 86400, 0)
        self.assertLessEqual(m, time.time())


if __name__ == "__main__":
    unittest.main()
