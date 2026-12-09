# Custom firmware for the Colmi R04 ring: research

Date: 2026-12-09. Research only. Nothing was sent to a ring and no DFU was run.

## Verdict

**Partly.** Custom firmware is technically possible for this ring family, but it is
not a good path for an early-warning heart rate alert.

- The OTA update is not signed. The app only adds a CRC16 and a byte-sum checksum.
  So the ring will most likely accept any image we send.
- One hobbyist (atc1441) has a vendor SDK, a firmware dump and a modded binary for
  the R02. Nobody has published a custom firmware with new features.
- The ring has **no vibration motor**. On-ring "alerts" can only be the green LED.
- The chip in the R04 is **not confirmed**. Sources disagree (BlueX RF03 vs Realtek
  RTL8762). A wrong image can brick the ring.
- Recovery needs SWD pads that sit under epoxy. That is close to a destructive repair.

**Risk rating: high** (brick risk, no proven recovery for the R04, no warranty after).

**Recommended path:** do the early warning on the phone. Halo already logs live HR
(`HrLoggingService`) and has `AlertEngine`. The phone can vibrate, notify and also
blink the ring LED with an existing stock command. No firmware change is needed.

## 1. Chip, flash and sensors

| Part | Finding | Source |
| --- | --- | --- |
| SoC (R02) | BlueX Micro **RF03**, ARM Cortex-M0, BLE stack in ROM | [atc1441/ATC_RF03_Ring](https://github.com/atc1441/ATC_RF03_Ring), [Hackaday 2024-06-16](https://hackaday.com/2024/06/16/new-part-day-a-hackable-smart-ring) |
| Flash / RAM | 512 KB flash, about 200 KB RAM | same |
| HR / SpO2 sensor | VCare VC30F | atc1441 |
| Accelerometer | STK8321 | atc1441 |
| Battery | about 17 mAh | atc1441 |
| Vibration motor | **none** (no room, not in teardown) | Hackaday and comments |
| Debug | SWD on P00 (SWCK) and P01 (SWDIO), under epoxy | atc1441, Hackaday |

Conflicting claims:

- Some lists name a **Realtek RTL8762** for R02/R03/R06 and an "RTL8762 ESF" for the R10
  ([PulseLoop hardware page](https://sakshambhutani.xyz/PulseLoopiOS/hardware/),
  a Gadgetbridge PR [#3896](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/3896)
  seen only as a search snippet).
- [wrcrooks/Colmi-Smart-Ring-Tools](https://github.com/wrcrooks/Colmi-Smart-Ring-Tools)
  says rings R01 to R10 use the RF03, but tested mainly R02 and R06.
- [Gadgetbridge](https://gadgetbridge.org/gadgets/rings/yawell/) does not list the R04
  and warns that some batches use different hardware.

The QRing app (v1.0.1.181) groups the R04 with the R01 to R06 rings in one device list
(`R01,R02,R03,...,R04,R05,R06,R11`), and our own app talks to the R04 with the same
command set as the R02. That points to the same platform, but it does **not** prove the
chip. Only opening a ring or reading a chip ID over SWD would.

## 2. How the QRing app does OTA

Found by reading the APK of `com.app.cq.ring` 1.0.1.181 (pulled read-only from the
phone, disassembled with `dexdump`). Class `com.oudmon.ble.base.communication.DfuHandle`,
used by `ui.device.dfu.DeviceFirmwareUpdateActivity`.

**BLE service.** The same "V2" service that Halo already uses for big data:

| Role | UUID |
| --- | --- |
| Service | `de5bf728-d711-4e47-af26-65e3012a5dc7` |
| Notify | `de5bf729-d711-4e47-af26-65e3012a5dc7` |
| Write | `de5bf72a-d711-4e47-af26-65e3012a5dc7` |

**Packet frame** (`addHeader`):

```
byte 0     0xBC                 magic
byte 1     opcode
byte 2..3  payload length       u16
byte 4..5  CRC16 of payload     (0xFFFF when there is no payload)
byte 6..   payload
```

**Flow:**

| Opcode | Step | Payload |
| --- | --- | --- |
| 0x01 | start DFU | none |
| 0x02 | init | `0x01`, image size (u32), CRC16 of file (u16), 16-bit byte sum of file (u16) |
| 0x03 | data | block index (u16, from 1) + up to 1024 bytes of image |
| 0x04 | check | none (ring verifies the whole image) |
| 0x05 | end | none (ring reboots into the new image) |

The app rejects files larger than 0xBB8000 bytes. The ring replies on the notify
characteristic in the same frame (status codes include OK, low battery, wrong format,
wrong size, wrong content).

**Signing:** none on the app side. The app sends the file exactly as downloaded and only
adds CRC16 and a byte sum. Hackaday and atc1441 also say the R02 OTA has "no signing,
no encryption". We cannot see if the ring bootloader checks anything else (for example a
header with a chip or model ID). atc1441's repo has an "OTA firmware header" image that
describes the header, which we did not read in full.

**Where images come from:** the app calls `POST app-update/last-ota` (and
`app-update/last-ota/china`) on the vendor API (`https://api1.qcwxkjvip.com/qcwx/` base;
static downloads are on `api2.qcwxkjvip.com`). It sends the hardware and firmware
version and gets back a `version` and a `downloadUrl`. We did not call this API.

**Ready-made flasher:** atc1441 hosts a Web Bluetooth OTA page,
[ATC_RF03_Writer](https://atc1441.github.io/ATC_RF03_Writer.html). It warns that it
cannot check the file and that a wrong file can brick the ring.

## 3. Has anyone flashed custom firmware?

- **atc1441** ([ATC_RF03_Ring](https://github.com/atc1441/ATC_RF03_Ring)) has a firmware
  dump, the BlueX SDKs (`SDK3_3.3.6`, `BLE_SDK_V2.1`, demos) and a modded R02 3.00.06
  binary ("FasterRawValuesMOD"). This is a binary patch, not a rebuilt firmware.
- A MIDI controller mod was reported
  ([techeblog](https://www.techeblog.com/colmi-r02-smart-ring-midi-controller-mod/)).
- wrcrooks has a `firmware-re/` folder that decompiles R02 firmware 3.00.06.
- No full open-source feature firmware for any Colmi ring was found.
- No documented recovery. Nobody describes whether a failed OTA falls back to a
  bootloader. The only safe recovery is SWD, which means scraping epoxy off a tiny
  board. Toolchain would be the BlueX SDK with `arm-none-eabi-gcc` or Keil.
- Gadgetbridge lists "firmware upgrade" as not supported for Colmi rings.

## 4. Can the stock firmware already do it?

- **No ring-side HR threshold** command exists in the known command lists
  ([Puxtril command list](https://colmi.puxtril.com/commands/),
  [tahnok/colmi_r02_client](https://github.com/tahnok/colmi_r02_client)).
  The ring only stores HR at a set interval and can stream live HR.
- **No vibration.** The ring has no motor, so a ring-side "buzz" is impossible even with
  custom firmware.
- **LED commands exist:** `0x50` "find device" lights the green LED for about 10 s
  (payload `0x55 0xAA`), and `0x0F` "blink twice" is listed by Puxtril. Not yet tested
  on the R04.
- **Phone-side** is already half built in Halo: `HrLoggingService` streams live HR and
  `domain/Alerts.kt` (`AlertEngine`) detects patterns.

### Effort and risk compared

| Option | What the user feels | Effort | Risk |
| --- | --- | --- | --- |
| Phone-side alert from live HR | phone vibration, notification, watch mirror | S | none |
| Phone-side alert + ring LED blink (`0x50`/`0x0F`) | phone alert + green ring LED | S | very low (stock command) |
| Binary patch of stock firmware | at most LED | L | high (brick) |
| Full custom firmware (BlueX SDK) | at most LED; HR logic on ring | L+ (weeks) | high (brick, no recovery) |

Custom firmware gives no better alert than the phone, because the phone has the motor.
Its only gain would be alerts while the phone is out of range, shown only as an LED.

## 5. Legal and safety

- Flashing your own ring is legal for personal use in the EU. It voids the warranty.
- Brick risk is high: unknown R04 chip, unknown bootloader fallback, ring in a sealed
  resin shell. Low battery during OTA is another risk (the protocol has a low-battery
  status).
- No recovery path is documented for the R04. If we ever try, use the **old ring
  R04_1DCF** as the test device, never the new one.
- Health data: an LED alert is not a medical device. Keep wording in the app as
  "notice", not "diagnosis".

## Recommended path

1. **Phone-side early warning (S).** Add a live HR rule to Halo: alert when HR stays
   above a user threshold (or above resting HR + X) for N minutes while the user is
   still (low steps). Use a high-priority notification with vibration, so a paired
   watch also buzzes.
2. **Ring LED as a second signal (S).** On alert, send stock command `0x50` (find
   device) to light the ring LED. First test it read-only style on R04_1DCF.
3. **Read the R04 firmware and hardware version (S).** Store it in Halo so we know which
   firmware each ring runs. Needs the coordinator's OK while the phone holds the ring.
4. **Only if still wanted: firmware study on the old ring (L).** Read atc1441's OTA
   header notes, compare with the image the vendor API returns for R04, and open the old
   ring to read the chip marking. Do not flash until the chip and a recovery path are
   confirmed.

## Not verified

- The R04 chip (RF03 vs RTL8762).
- Whether the ring bootloader checks more than CRC16 and byte sum.
- Whether a failed OTA leaves a working bootloader.
- That `0x50` and `0x0F` work on the R04.
- The full ring reply codes for each DFU opcode.
