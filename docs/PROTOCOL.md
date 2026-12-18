# CEC Remote Protocol Specification

| | |
|---|---|
| **Document** | CEC-REMOTE-PROTOCOL |
| **Version** | 1.0 |
| **Date** | 2026-12-18 |
| **Status** | Published |
| **Applies to** | Dock firmware 1.8 (CECRT950ProBase) on the Radtel RT-950 Pro; CEC Remote for Android 1.1; CEC BT Voice 0.2 |
| **Author** | Ian Lee, KD8CEC |

## Abstract

This document specifies the protocol between a phone, or any other Bluetooth LE central, and a Radtel RT-950 Pro that
runs the **Dock** firmware. It covers the Bluetooth LE link, the FT-817 compatible CAT commands, the CEC extensions for
reading and writing the radio's data, the CECBridge block transfer, the HamClock data relay and the CEC BT Voice audio
stream. CEC Remote for Android is the reference implementation of the phone side.

## Conventions

The key words **MUST**, **MUST NOT**, **SHOULD**, **SHOULD NOT** and **MAY** are used as described in RFC 2119 and RFC 8174
when they appear in bold capitals.

| Convention | Meaning |
|---|---|
| Byte values | Hexadecimal. In running text and tables `0x` is written only for addresses and where a value could be misread |
| Multi-byte integers | Little-endian, unless stated otherwise |
| `u8` `u16` `u32` `i16` `i32` | Unsigned and signed integers of that many bits |
| **f10** | A frequency in units of 10 Hz: 145.50000 MHz = 14550000 |
| **DB**, **DC**, **DD** | The CAT command codes of the extension read, the extension write and the block transfer |
| TX, RX | In examples: bytes sent by the phone, bytes received from the radio |
| Central, phone | The Bluetooth LE central that implements the client side |
| Dock | The firmware that answers on the radio |

Sentences that describe what "the app" does document the reference implementation and are informative. Everything else is
normative.

## Contents

1. [Overview and architecture](#1-overview-and-architecture)
2. [Bluetooth LE link](#2-bluetooth-le-link)
3. [Session start and return to CAT](#3-session-start-and-return-to-cat)
4. [FT-817 CAT commands](#4-ft-817-cat-commands)
5. [CEC extension: DB read and DC write](#5-cec-extension-db-read-and-dc-write)
6. [CEC extension address map](#6-cec-extension-address-map)
7. [Identification, live status, clock and position](#7-identification-live-status-clock-and-position)
8. [SPI read window](#8-spi-read-window)
9. [App pool and app management](#9-app-pool-and-app-management)
10. [Settings tree](#10-settings-tree)
11. [disk0](#11-disk0)
12. [QSO log, memory channels and radio log](#12-qso-log-memory-channels-and-radio-log)
13. [HF forecast (SWPC) sector](#13-hf-forecast-swpc-sector)
14. [CECBridge block transfer (DD)](#14-cecbridge-block-transfer-dd)
15. [HamClock data relay](#15-hamclock-data-relay)
16. [BT Voice protocol (CEC BT Voice)](#16-bt-voice-protocol-cec-bt-voice)
17. [Timing and throughput limits](#17-timing-and-throughput-limits)
18. [Error handling](#18-error-handling)
19. [Security considerations](#19-security-considerations)
20. [Conformance](#20-conformance)

Appendices: [A. Reference algorithms](#appendix-a-reference-algorithms), [B. Verification](#appendix-b-verification), [C. Revision history](#appendix-c-revision-history)

---

## 1. Overview and architecture

The radio's Bluetooth module is a transparent BLE-to-UART bridge. Everything the phone sends arrives at the
Dock's Bluetooth UART (USART1), and everything the Dock or a radio app sends on that UART is delivered to the
phone as notifications. The protocol has no pairing and no authentication step (section 19).

The Bluetooth port carries exactly one of three conversations at a time:

| Mode | Who talks | Framing |
|---|---|---|
| **CAT** (default) | Dock firmware | Yaesu FT-817 CAT, 5-byte frames, plus the CEC extensions DB / DC and the CECBridge block command DD |
| **BT Voice** | Radio app *CEC BT Voice* | Binary frames `A7 5C type len payload sum` |
| **HamClock relay** | Radio app *HamClock* (Link = Bluetooth) | ASCII lines `$HQ,...*XX` / `$HC,...*XX` |

The phone moves between these modes by starting or stopping the radio app that owns the port. CAT is always
the resting state.

```mermaid
flowchart LR
    subgraph Phone["Android phone - CEC Remote"]
        UI["App pages<br/>Radio, Apps, Disk, Setup, Memory"]
        VL["Voice lab"]
        HC["HamClock relay"]
        L["Link worker<br/>(one job at a time)"]
        BLE["BLE byte pipe<br/>FFE0 / FFE1"]
        UI --> L --> BLE
        VL --> BLE
        HC --> BLE
    end
    MOD["Radio BLE module<br/>UART 9600 Bd"]
    BLE <-->|"GATT write / notify"| MOD
    subgraph Radio["RT-950 Pro - Dock firmware"]
        CAT["FT-817 CAT + CEC DB/DC<br/>+ CECBridge DD"]
        BTV["CEC BT Voice app<br/>(Codec2)"]
        HCA["HamClock app"]
    end
    MOD <-->|"USART1"| CAT
    MOD <-->|"USART1 (app owns port)"| BTV
    MOD <-->|"USART1 (app owns port)"| HCA
```

---

## 2. Bluetooth LE link

| Item | Value |
|---|---|
| Service | `0000FFE0-0000-1000-8000-00805F9B34FB` |
| Data characteristic | `0000FFE1-0000-1000-8000-00805F9B34FB` (notify: radio to phone, write: phone to radio) |
| CCCD | `00002902-0000-1000-8000-00805F9B34FB`, written with enable-notification |
| Module UART speed to the Dock | 9600 Bd, 8N1 |
| ATT MTU | 23 (20 bytes of payload per packet) |
| Connection priority | High (requested after connecting) |
| Advertised name | The module advertises as "walkie-talkie"; the app lists devices that advertise FFE0 or whose name contains "walkie" first |

### 2.1 Requirements

- The central **MUST** enable notifications on FFE1 before it sends the first command.
- The central **MUST NOT** put more than 20 bytes into one write while the MTU is 23.
- The central **MUST NOT** send faster than the module's UART can pass the bytes on: 11 bit times per byte at 9600 Bd, about
  22.9 ms for a 20-byte packet. It **SHOULD** have only one write outstanding at a time.
- Packet boundaries carry no meaning. A receiver **MUST** treat the notifications as one byte stream: a reply can be split over
  several notifications, and two replies can share one.
- The central **MUST NOT** write to characteristic FF31. It holds the module's own settings.

### 2.2 Informative notes

- *Write without response* is used when the characteristic supports it, otherwise *write with response*.
- The Dock starts the Bluetooth UART at 9600 Bd. It changes between 9600 and 115200 Bd by itself if most bytes of a second arrive
  with framing errors; the modules measured so far all use 9600 Bd.
- Measured on a real radio on 2026-12-17: the module passes at most about 450 B/s to the phone. Above about 600 B/s it stalls
  for seconds.
- On Android the first connection attempt often ends with status 133. The app tries again up to 4 times and waits
  600 ms x attempt between the tries.

---

## 3. Session start and return to CAT

### 3.1 Requirements on the radio

- Bluetooth on.
- **CAT on Bluetooth** on (radio setting).
- APRS TNC not set to Bluetooth.
- No radio app that owns the Bluetooth port running, except the cases below.

If CAT on Bluetooth is off, or APRS KISS uses Bluetooth, or an app owns the port, the Dock does not answer CAT
on Bluetooth.

### 3.2 Hello

After the BLE link is ready, a client **SHOULD** identify the Dock before anything else, as the app does:

1. DB read of `0x1000`, 40 bytes (identification text, e.g. `CECRT950ProBase Dock FT-817 CAT 1.0`).
2. DB read of `0x2000`, 10 bytes (capability bits in byte 9).
3. DB read of `0x2100`, 8 bytes (Dock API version in byte 6).

If the identification succeeds the link is *online* and status polling begins. A client **MUST** check capability bit 3 (Dock
firmware) before it uses an extension of this document, bit 4 before the clock and position service, and bit 5 before a DD block
(section 7.1).

### 3.3 Fallback: BYE

If the identification gets no answer, the radio may still be running CEC BT Voice (for example the phone app
was closed while the voice lab was on). The app then sends the BT Voice **BYE** frame and tries again:

```
A7 5C 02 00 02
```

BYE ends CEC BT Voice; the app exits and the Bluetooth port returns to the Dock's CAT. The app waits 1.5 s,
discards any received bytes and retries the identification, up to 3 times in total. If there is still no CAT
answer the app reports that the radio does not answer CAT on Bluetooth.

### 3.4 Who owns the pipe

A client **MUST** finish one exchange (command, then its whole reply or its timeout) before it starts the next: the Dock's CAT is not
re-entrant. The app has one link worker for this. While the voice lab or
the HamClock relay is active, the worker does not poll and does not send CAT commands. When either ends, the
app runs the hello sequence again.

---

## 4. FT-817 CAT commands

Every CAT command is a 5-byte frame `P1 P2 P3 P4 CMD`. The Dock drops a partial frame after a gap of more than
50 ms.

| CMD | Name | P1..P4 | Reply | App |
|---|---|---|---|---|
| 01 | Set frequency | 4 bytes packed BCD, 8 digits, 10 Hz units, most significant digit first | `00` | yes |
| 03 | Read frequency and mode | any | 5 bytes: frequency as in 01, mode code | no |
| 07 | Set mode | P1 = mode code (4.1), rest 00 | `00` | yes |
| 08 | **PTT on** (transmits) | any | `00` | no |
| 88 | PTT off | any | `00` | no |
| 81 | Toggle VFO A/B | any | `00` | yes |
| 00 | Lock on | any | `00`, or `F0` if it was locked already | no |
| 80 | Lock off | any | `00`, or `F0` if it was not locked | no |
| 02, 82, 0F, 8F, BC | Accepted without effect | any | `00` | no |
| E7 | Receiver status | any | 1 byte (4.2) | yes |
| F7 | Transmitter status | any | 1 byte: `80` = receiving, `08` = transmitting | no |
| BB | Read "EEPROM" | P1 P2 = address, **big-endian** | 2 bytes (4.3) | yes |
| BD | Read meters | any | `00 00` | no |
| DB, DC, DD | CEC extensions | sections 5 and 14 | | yes |

Any other command is answered with `00`. Frequency and mode are taken only while the radio shows its main screen; the reply is
`00` in every case, so a client that needs certainty **SHOULD** read the live status back (section 7.1).

> **Transmitting.** Command 08 keys the transmitter. CEC Remote never sends it. An implementation that does **MUST** leave the
> decision to a licensed operator, and **MUST** send 88 as soon as the operator releases the key or the link is in doubt.

### 4.1 Mode codes

| Code | Mode |
|---|---|
| 00 | LSB |
| 01 | USB |
| 02 | CW |
| 03 | CW-R |
| 04 | AM |
| 08 | FM |
| 0A | DIG |
| 0C | PKT |
| 88 | FM-N |

### 4.2 E7 reply

```
bit 7    0 = squelch open, 1 = squelch closed
bits 6-0 S-meter, 0..15: 0..9 = S0..S9, 10..15 = about 10 dB more per step
```

### 4.3 BB replies

| Address | Reply |
|---|---|
| `00 55` | First byte: bit 7 = 1, bit 0 = 1 when VFO B is selected. Second byte 0 |
| `00 57` | First byte: bit 6 = 1 when the lock is on. Second byte 0 |
| others | `00 00` |

### 4.4 Examples

Set 145.50000 MHz (f10 = 14550000):

```
TX  14 55 00 00 01
RX  00
```

Read which VFO is selected:

```
TX  00 55 00 00 BB
RX  80 00        VFO A   (81 00 = VFO B)
```

---

## 5. CEC extension: DB read and DC write

The CEC extension uses two extra CAT commands. Both use the same 5-byte frame.

### 5.1 DB: read

```
Request   A_lo A_hi  N_lo N_hi  DB        address and length, little-endian
Reply     02  data[N]  SUM  00            SUM = (02 + all data bytes) & FF
```

- N **MUST** be 1..256. The Dock cuts a larger N to 256.
- Over Bluetooth a client **SHOULD** read at most **64 bytes per request** and split longer reads. The module was observed to lose
  replies of about 192 bytes and more.
- The client **MUST** check the start byte and SUM before it uses the data.
- An address that is not mapped reads as `FF`.
- The app retries a failed or corrupt read up to 3 times, 80 ms apart.
- Read timeout used by the app: 900 ms + N x 12000 / 9600 + 300 ms.

Example: read the 40-byte identification at `0x1000`:

```
TX  00 10 28 00 DB
RX  02  <40 bytes of text>  SUM  00
```

### 5.2 DC: write one byte

```
Request   A_lo A_hi  V  CHK  DC           CHK = (A_lo + A_hi + V) & FF
Reply     77 00   accepted
          56 00   refused (bad checksum, address not writable, or value not allowed)
```

The app retries up to 3 times when there is no answer, and treats `56` as a refusal. Timeout 1.5 s.

Example: stop the running app (`0x334B` = 13131, value `45`):

```
TX  4B 33 45 C3 DC
RX  77 00
```

### 5.3 Latched reads

Several read areas are *latched*: reading the first address of the area takes a snapshot, and the following
addresses return bytes of that snapshot. A client **MUST** read such an area from its first address on, and
**MUST NOT** read another latched area before it has read the rest: some areas share one buffer. Reading the area in several
pieces is allowed. Latched areas used by the app: `0x3400` (clock), `0x3410` (position), `0x3040`
(settings node), `0x3080` (option label), `0x30A0` (editor text), `0x3110` (settings metadata), `0x3500`
(disk0 summary), `0x3510` (disk0 file info), `0x3556` (disk0 file data).

---

## 6. CEC extension address map

Addresses that are not listed are reserved. A client **MUST NOT** write to a reserved address.

| Address | R / W | Size | Content |
|---|---|---|---|
| `0x0000`... | R | `0x2000` byte 8 | Radio settings block. Its layout changes between Dock versions: use the settings tree (section 10) instead |
| `0x1000` | R | up to 40 | Identification text, NUL-terminated |
| `0x2000` | R | 16 | Live status (section 7.1) |
| `0x2100` | R | 12 | App pool summary (section 9.1) |
| `0x2110 + 16n` | R | 16 | App directory entry n (section 9.2) |
| `0x27F0` | R | 4 | Radio log: total bytes written to the log (u32) |
| `0x27F4`, `0x27F8` | R | 4 each | For debuggers |
| `0x2800`..`0x29FF` | R | 512 | Radio log ring |
| `0x3000`..`0x3002` | W | 3 | SPI read window base, 24-bit |
| `0x3010`, `0x3011` | W | 2 | Allocation request, KB |
| `0x3014`..`0x3017` | R | 4 | Allocated address for the request (0 = no space) |
| `0x3020` | W | 1 | Selected app index (for run, delete, menu) |
| `0x3021` | W | 1 | Entry of the selected app (for run) |
| `0x3030`..`0x3033` | W | 4 | Settings tree path (up to 4 indices) |
| `0x3034` | W | 1 | Settings tree path depth (0..4) |
| `0x3035` | W | 1 | Option index for the option label read |
| `0x3036` | W | 1 | Choose option (changes the setting as from the radio menu, saved) |
| `0x3037` | W | 1 | 1 = store the editor text written at `0x30A0`; 2 = run the action or editor on the radio |
| `0x3040` | R | 52 | Settings node |
| `0x3080` | R | 24 | Label of the option selected at `0x3035` |
| `0x30A0`..`0x30B7` | R / W | 24 | Editor value as text / new editor text |
| `0x30C0`..`0x3100` | R / W | | TX ranges (used by the Manager; not used by the app) |
| `0x3110` | R | 108 | Settings node metadata |
| `0x3200`..`0x3293` | | | Hardware diagnostics of the firmware. **MUST NOT** be written |
| `0x3300` | R | 2 | QSO log record count (u16) |
| `0x3302` | R | 2 | QSO log maximum records (u16) |
| `0x334B` (13131) | W | 1 | Command register (section 6.1) |
| `0x3400` | R / W | 12 | Clock |
| `0x3410` | R / W | 16 | Position |
| `0x3500` | R | 12 | disk0 summary |
| `0x3510` | W 1 / R 52 | | disk0 file index / file info |
| `0x3550`, `0x3551` | W | 2 | disk0 read: file id |
| `0x3552`..`0x3555` | W | 4 | disk0 read: offset |
| `0x3556` | R | 242 | disk0 read: count u16 + up to 240 data bytes |
| `0x4000`..`0x7FFF` | R | 16 KB | SPI read window |

### 6.1 Command register `0x334B` (13131)

| Value | Meaning | Used by the app |
|---|---|---|
| 41 | Menu icon of the selected entry on | no |
| 44 | Delete the app selected at `0x3020` | yes |
| 45 | Stop the running app | yes |
| 46 | Skin off (built-in look) | no |
| 48 | Next programming session ends without restart | no |
| 49 | Rescan packages | no |
| 4B | Activate or switch off a resident package | no |
| 4E | Keyboard off | no |
| 4F | Resident (audio) app off | no |
| 50 | Cable to 115200 for programming, 60 s | no |
| 51 | Restart the radio | no |
| 52 | Menu icon of the selected entry off | no |
| 53 | Save settings to flash | no |
| 54 | Store TX ranges | no |
| 56 | Allow the voice area in the next programming session | no |
| 58 | Run the entry selected at `0x3020` / `0x3021` | yes |
| 71 | Clear the QSO log | yes |

An unknown value returns `56`.

---

## 7. Identification, live status, clock and position

### 7.1 Live status `0x2000`

| Offset | Size | Content |
|---|---|---|
| 0 | 4 | Frequency f10 (u32) |
| 4 | 1 | Mode (FT-817 mode code, section 4.1) |
| 5 | 1 | Screen (UI mode) number; 0 = main screen |
| 6 | 1 | Transmitting (nonzero = TX) |
| 7 | 1 | S-meter |
| 8 | 1 | Size of the settings block |
| 9 | 1 | Capabilities: bit 0 = programming session may replace the start-up picture; bit 3 = Dock firmware (CPK1 packages); bit 4 = clock / position service; bit 5 = CECBridge blocks (DD) |
| 10 | 2 | Free stack (u16) |

The app reads 8 bytes for the periodic status and 10 bytes during hello. It checks bit 3 (Dock), bit 4
(clock) and bit 5 (CECBridge).

The periodic status also sends E7 (squelch) every time and BB `00 55` (VFO) every fourth poll. The app waits
250 ms between polls.

### 7.2 Clock `0x3400`

Write:

| Address | Content |
|---|---|
| `0x3400`..`0x3403` | UTC Unix seconds (u32). Writing `0x3400` latches the moment. |
| `0x3404`, `0x3405` | Milliseconds (u16) |
| `0x3406` | `54` ('T') sets the clock. The Dock adds the seconds elapsed since the `0x3400` write. Source is recorded as Bluetooth when set over Bluetooth. |

Read `0x3400`..`0x340B`: unix u32, ms u16, source, valid, age in seconds u32.
Source values: 0 none, 1 GPS, 2 Manager (cable), 3 Bluetooth, 4 RF, 5 sleep, 6 app, 7 GPS module clock without fix.

### 7.3 Position `0x3410`

Write:

| Address | Content |
|---|---|
| `0x3410`..`0x3413` | Latitude, int32, degrees x 1e6 |
| `0x3414`..`0x3417` | Longitude, int32, degrees x 1e6 |
| `0x3418`, `0x3419` | Altitude, int16, metres |
| `0x341A` | `50` ('P') stores the position (source Manager) in SPI flash. Out-of-range coordinates return `56`. |

Read `0x3410`..`0x341F`: latitude i32, longitude i32, altitude i16, source, saved, Unix time obtained u32.
Source values: 0 none, 1 GPS, 2 last GPS, 3 Manager, 4 APRS, 5 app, 6 locator.

---

## 8. SPI read window

Raw SPI flash is read through a 16 KB window:

1. DC write the 24-bit window base (aligned down to a multiple of `0x4000`) to `0x3000`, `0x3001`, `0x3002`.
2. DB read from `0x4000 + (address & 0x3FFF)`.

The app reads at most 256 bytes per request and never crosses a window boundary in one read. It remembers the
current window base, but forgets it after 2 s without a window read, and after errors or cancellation.

The app uses the window for CPK1 package headers, the QSO log (at `0x061000`), memory channels (zone z at
`z x 99 x 32`) and the HF forecast header (at `0x2FF000`).

---

## 9. App pool and app management

### 9.1 Pool summary `0x2100`

| Offset | Size | Content |
|---|---|---|
| 0 | 1 | Directory entries (count) |
| 1 | 1 | Maximum entries |
| 2 | 2 | Free KB |
| 4 | 2 | Total KB |
| 6 | 1 | Dock API version |
| 7 | 1 | Running app index (255 = none) |
| 8 | 2 | Reserved KB |
| 10 | 1 | `D0` = Dock marker (entries are CPK1 packages) |
| 11 | 1 | Running entry |

### 9.2 Directory entry `0x2110 + 16n`

| Offset | Size | Content |
|---|---|---|
| 0 | 1 | Low nibble: state (1 = installed package, 2 = deleted package or free span listed in the directory). High nibble: kind (0 app, 1 skin, 2 audio/resident, 3 keyboard) |
| 1 | 1 | Shown in menu (1 for installed packages) |
| 2 | 1 | Pool region |
| 3 | 1 | Running / active |
| 4 | 4 | SPI address |
| 8 | 4 | Image size |
| 12 | 4 | Span in bytes (package + settings + data area) |

For installed packages the app reads the first 128 bytes of the package through the SPI window to get the
CPK1 header:

| Offset | Size | Content |
|---|---|---|
| 0 | 4 | Magic `CPK1` (`43 50 4B 31`) |
| 4 | 4 | Format fields, see the package format document of the [Dock SDK](https://github.com/phdlee/RT950-DockSDK/blob/main/docs/PACKAGE_FORMAT.md) |
| 8 | 4 | Package size |
| 12 | 4 | CRC |
| 16 | 16 | Name |
| 32 | 8 | Version |
| 40 | 16 | Author |
| 56 | 64 | Description |
| 120 | 2 | Kind code |
| 122 | 2 | Role |
| 124 | 2 | Settings bytes (cfg) |
| 126 | 2 | Data area, KB |

### 9.3 Run, stop, delete

| Action | Steps |
|---|---|
| Run app n, entry e | DC `0x3020` = n; if e > 0: DC `0x3021` = e; DC 13131 = `58` |
| Stop running app | DC 13131 = `45` |
| Delete app n | DC `0x3020` = n; DC 13131 = `44` (returns `56` if refused, e.g. running) |

The voice lab starts CEC BT Voice with "run app" after finding it by name in the directory.

### 9.4 Install a package

Installation uses CECBridge blocks (section 14); there is no programming session and no restart.

1. If an app is running: stop it (13131 = `45`), wait 1 s.
2. Read the directory. If a package with the same name exists, it is an update: save its settings sector (if
   any) and the part of its data area that fits in the new package, then delete it. Packages with the same
   nonzero role and kind code are also deleted.
3. Compute the span: `align4k(size) + (cfg ? 4096 : 0) + data_kb x 1024`.
4. DC `0x3010` / `0x3011` = span in KB (rounded up); DB read `0x3014`, 4 bytes = allocated address. 0 means no
   free space.
5. Erase every 4 KB sector of the span (DD op 02).
6. Program the package in 256-byte pieces (DD op 01). All-`FF` pieces are skipped. The first 256 bytes (the
   header with the magic) **MUST** be written **last**, so an interrupted install never looks like a valid package.
7. Write back the saved settings sector and data area, if any.
8. Rescan (DD op 03).

The app estimates about 1 minute per 20 KB over Bluetooth.

---

## 10. Settings tree

The radio's settings menu is exposed as a tree. A node is addressed by a path of up to 4 indices and a depth.

| Step | Address | |
|---|---|---|
| Set path | W `0x3030`..`0x3033`, W `0x3034` = depth | Unused path bytes are 0 |
| Read node | R `0x3040`, 52 bytes | name[24], type, n, cur, icon, label[24] |
| Read option label | W `0x3035` = option; R `0x3080`, 24 bytes | |
| Choose option | W `0x3036` = option | `56` if refused |
| Read metadata | R `0x3110`, 108 bytes | flags, edit, maxlen, pad, min i32, max i32, unit[6], help[90] |
| Read editor text | R `0x30A0`, 24 bytes | |
| Store editor text | W `0x30A0`..`0x30B7` = text, NUL padded; W `0x3037` = 1 | |
| Run action / editor | W `0x3037` = 2 | The screen opens on the radio |

Node types: 0 submenu (n = children), 1 option (n = options, cur = current option), 2 action, 3 editor.
A node at a bad path reads with type `FF`.

Metadata: edit 0 = none, 1 = number min..max with unit, 2 = text up to maxlen characters. Flags:
1 = the setter restarts the radio, 2 = opens a dialog over the app, 4 = can be run.

The app caches the path it last wrote and only rewrites the bytes that changed.

---

## 11. disk0

disk0 is the radio's file store.

### 11.1 Listing

| Address | Content |
|---|---|
| R `0x3500`, 12 | count u16, free u32, total u32, writing u8, 0 |
| W `0x3510` = index; R `0x3510`, 52 | id u16, type, param, rate u16, app, flags, utc[6], sectors, 0, size u32, stored u32, name[28] |

- utc[6]: year - 2000, month, day, hour, minute, second. `FF` in the first byte means no time.
- An entry with id 0 is empty.
- flags bit 0: stored LZ4-compressed (size is the original size, stored the size in the file store; reads return the original
  bytes). flags bit 7: a compressed file that was never closed.
- Types: 1 voice recording, 2 data, 3 music, 4 font, 5 TLE, 6 SW list, 7 dirs, 8 sat info, 9 repeaters,
  10 POI, 11 CW messages, 12 frequency database, 13 FM list, 16 and up app files.

### 11.2 Download

1. W `0x3550`, `0x3551` = file id.
2. For each chunk: W `0x3552`..`0x3555` = offset (only the bytes that changed), then R `0x3556`, 242 bytes:
   count u16 followed by up to 240 data bytes. count 0 means end of file.

### 11.3 Upload and delete

Uploads and deletes use CECBridge blocks (section 14):

| Op | Payload | Notes |
|---|---|---|
| 10 | type, param, flags, utc[6], name | Start a new file. The app sends param 0, flags 0, current UTC and a name of at most 27 characters. `42` = the radio is writing another file; `4E` = disk0 full |
| 11 | up to 256 data bytes | Append |
| 12 | none | Close. A file of the same name that existed before is deleted only now |
| 13 | name (at most 28 bytes) | Delete; `56` = not found |

A file left open for 30 s is closed and deleted by the Dock.

---

## 12. QSO log, memory channels and radio log

| Data | How |
|---|---|
| QSO log count | R `0x3300`, 2 bytes (count), `0x3302` (maximum) |
| QSO records | SPI window at `0x061000 + i x 32`, 32 bytes per record |
| Clear QSO log | DC 13131 = `71` |
| Memory channels | SPI window, zone z at `z x 99 x 32`, 99 records of 32 bytes |
| Radio log length | R `0x27F0`, 4 bytes, total bytes ever written |
| Radio log ring | R `0x2800`, 512 bytes. The newest min(total, 512) bytes end at position (total mod 512) |

---

## 13. HF forecast (SWPC) sector

The 27-day HF forecast (format CPF1) is kept in SPI sector `0x2FF000`. A client reads its 32-byte header through the SPI window
(section 8).

To send a forecast over Bluetooth:

1. Upload the CPF1 image as the disk0 file `propmap.cpf`, type 2 (section 11.3).
2. The Dock looks for that file about once a minute. If it is valid and newer than the copy in the sector, the Dock writes the
   sector, the header last, and then deletes the file from disk0.

A direct write to `0x2FF000` with DD operations is refused with status `56` by Dock 1.8, because the sector is not part of the
app pool (section 14.3). The app tries the erase first and uploads the file when it is refused, so that it would also work with a
Dock that accepts the direct write.

---

## 14. CECBridge block transfer (DD)

CECBridge blocks write SPI flash and disk0 files through the CAT port without a programming session and
without a restart.

### 14.1 Format

```
Header (5 bytes)    op  len_lo  len_hi  seq  DD
Radio answers       '>' (3E)  ready, send the body
                    '!' (21)  busy or too long: send the header again later
Body                payload[len]  CRC_hi  CRC_lo
Radio answers       status  seq  00
```

- len is the payload length, at most 260 (BRG_MAX).
- seq is 1..255. It **MUST** differ from the seq of the previous block: an FAPPEND with the same seq as the block before is taken
  for a repetition (14.3). When a block is *repeated* because its answer was lost, the seq **MUST** stay the same.
- The client **MUST NOT** send the body before it has received `3E`.
- CRC is CRC-16/XMODEM (polynomial `1021`, initial value `0000`, no reflection, no final XOR), computed over
  the 4 header bytes `op len_lo len_hi seq` and the payload, sent big-endian.
- The Dock drops a partly received block after 1.5 s without a byte.
- After a block header on a port, for 3 s the Dock answers any CAT frame other than DB / DC on that port with
  `00` and does not execute it, so a frame that is out of step can never key PTT or change the frequency.

### 14.2 Status codes

| Status | Meaning |
|---|---|
| 77 | OK |
| 56 | Refused (bad address, protected area, no open file, not found) |
| 43 | CRC error or bad length |
| 42 | Busy (disk0 is being written by the radio) |
| 4E | No space |
| 45 | Read-back verification failed |

#### 14.2.1 Repeating a block

A client **MUST** be prepared to repeat a block:

| What happens | What to do |
|---|---|
| `21` instead of `3E` | Wait about 300 ms, send the header again |
| Status `43` | Wait about 120 ms, send header and body again with the same seq |
| No answer, an answer with another seq, or a run of `00` | The radio has lost the block. Send nothing for at least 1.5 s, so that it drops the rest, then send header and body again |

The app gives up after 5 tries. A `00` as the answer to the very first header means a Dock without DD.

### 14.3 Operations

| Op | Name | Payload | Rules |
|---|---|---|---|
| 01 | PROG | u32 address + 1..256 bytes | Program SPI flash (must be erased first); the Dock reads it back. Only free areas of the app pool; never a sector of an installed package or the Dock configuration sector (`0x07F000`) |
| 02 | ERASE | u32 address | Erase the 4 KB sector at that address (must be 4 KB aligned, same rules) |
| 03 | RESCAN | none | Rescan the app pool |
| 10 | FCREATE | type, param, flags, utc[6], name | New disk0 file. Payload 10..37 bytes, otherwise `43` |
| 11 | FAPPEND | data | Append to the open file. If the same seq is received again, the previous result is returned without appending twice |
| 12 | FCLOSE | none | Finish the file |
| 13 | FDELETE | name | Delete a disk0 file |

### 14.4 Examples

Erase request for the forecast sector `0x2FF000`, seq 1. The sector is outside the app pool, so the Dock
refuses it, and the app uploads `propmap.cpf` instead (section 13):

```
TX  02 04 00 01 DD
RX  3E                                   '>'
TX  00 F0 2F 00 11 BB                    payload + CRC 11BB
RX  56 01 00                             refused
```

Rescan, seq 2 (payload empty, the body is only the CRC):

```
TX  03 00 00 02 DD
RX  3E
TX  BB 9E
RX  77 02 00
```

Program 4 bytes `43 50 4B 31` at `0x123000` (illustrative address), seq 3:

```
TX  01 08 00 03 DD
RX  3E
TX  00 30 12 00 43 50 4B 31 18 3C
RX  77 03 00
```

---

## 15. HamClock data relay

When the HamClock app runs on the radio with Link = Bluetooth, it owns the Bluetooth port and asks a relay for
its data. CEC Remote can act as that relay: it fetches the data from the internet and answers over BLE. While
the relay runs, CAT is not used.

### 15.1 Line format

```
$ BODY * XX <CR> <LF>
```

- BODY is comma-separated ASCII, starting with `HQ` (HamClock to relay) or `HC` (relay to HamClock).
- XX is the XOR of all bytes of BODY, two uppercase hex digits.
- Lines longer than 300 bytes without a newline are discarded by the phone. The phone limits BODY to 244
  characters.
- In text fields the phone replaces `,` with `;` (except in free text fields) and `$` and `*` with spaces, and
  keeps only printable ASCII.
- A receiver **MUST** ignore a line with a bad checksum, an unknown type or too few fields, and **MUST** accept additional fields at
  the end. An empty field means that the value is not known.
- At most 250 bytes from `$` to the line end. HamClock has one GET open at a time.

### 15.2 HamClock to relay (`$HQ`)

| Line | Meaning |
|---|---|
| `HQ,HELLO,1,CALL,GRID,LAT,LON` | Sent every 3 s while waiting for a relay. LAT / LON in degrees x 100. `NOCALL` if no callsign is set |
| `HQ,GET,TOPIC` | Request one topic |
| `HQ,PING` | Keep-alive, sent after 15 s without sending |
| `HQ,BYE` | HamClock closes the link |

### 15.3 Relay to HamClock (`$HC`)

| Line | Meaning |
|---|---|
| `HC,HI,1,NAME,TOPICS` | Answer to HELLO. NAME = `CEC Remote`. TOPICS = `TM;SW;BC;KP;XR;SF;SN;WD;DX;PO;CT;NW` |
| `HC,PONG` | Answer to PING |
| data lines | One or more records for the requested topic (below) |
| `HC,END,TOPIC,N` | End of the answer, N records |
| `HC,ERR,TOPIC,fetch failed` | The data could not be fetched |
| `HC,BYE,relay stopped` | The phone stops the relay |

Data lines sent by the phone:

| Topic | Line | Notes |
|---|---|---|
| TM | `HC,TM,unix` | UTC time |
| SW | `HC,SW,unix,sfi,ssn,a,kp10,xray,wind,density10,bz10,bt10,aurora,protonflux,geomag,noise,muf10` | kp, bz, bt (nT), density (per cm3) and muf (MHz) x 10. The app leaves density10 and bt10 empty |
| BC | `HC,BC,xxxxxxxx` | 8 band conditions, day then night, `G` / `F` / `P` / `-` |
| KP | `HC,KP,t0,step,n,v...` | Kp x 10 |
| XR | `HC,XR,t0,1800,n,v...` | X-ray, 48 half-hour values, value = 10 log10(flux) + 90 |
| SF | `HC,SF,t0,step,n,v...` | 10.7 cm flux, daily |
| SN | `HC,SN,t0,step,n,v...` | Sunspot number, daily |
| WD | `HC,WD,t0,3600,n,wind...bz10...` | Solar wind and Bz; older points dropped to fit the line length |
| DX | `HC,DX,unix,khz10,call,spotter,lat10,lon10,text` | Up to 12 spots, one line each. khz10 = frequency in kHz x 10 (units of 100 Hz, **not** f10). lat10, lon10 = degrees x 10; the app leaves them empty |
| PO | `HC,PO,unix,khz10,activator,reference,lat100,lon100,mode,name` | Up to 10 POTA spots, khz10 as above, position in degrees x 100 |
| CT | `HC,CT,t0,t1,name` | Up to 6 contests |
| NW | `HC,NW,ARRL,title` | Up to 4 news titles |

For list topics the first record of a run starts the list again on the HamClock side.

### 15.4 Timing

- The phone sends the data lines of one answer with 25 ms between lines.
- The phone gives up if no HELLO arrives within 20 s, or if HamClock is silent for 120 s.
- HamClock waits up to 25 s for an answer to GET and returns to listening if nothing is received for 45 s.
- When the relay ends, the phone sends `HC,BYE,relay stopped`, waits for the bytes to go out, waits 400 ms,
  discards input, waits 800 ms, and then says hello to the Dock again.
- Detection is passive: the app looks for `$HQ,HELLO` in the unread bytes about once a minute, and after a
  failed hello or three failed status polls, without sending anything to the radio.

### 15.5 Examples

```
$HQ,GET,SW*4B
$HC,PONG*31
$HC,END,SW,1*5D
$HC,HI,1,CEC Remote,TM;SW;BC;KP;XR;SF;SN;WD;DX;PO;CT;NW*5A
$HC,BYE,relay stopped*7F
```

---

## 16. BT Voice protocol (CEC BT Voice)

CEC BT Voice is a radio app that sends the receiver's audio to the phone, compressed with Codec2. While it
runs it owns the Bluetooth port (opened at 9600 Bd), so CAT is not available. The audio goes one way only,
radio to phone: there is no phone microphone audio and no PTT in this protocol.

### 16.1 Starting

1. The phone finds the app named `CEC BT Voice` in the app directory and starts it over CAT (section 9.3).
2. The phone takes the pipe (the link worker stays quiet) and waits 1.5 s.
3. The phone discards received bytes and sends **HELLO** with version 2.
4. CEC BT Voice answers with **INFO** and **STATUS**.
5. Until INFO arrives, the phone repeats HELLO every 2 s.

### 16.2 Stopping

1. The phone sends RXAUD 0, then **BYE**.
2. CEC BT Voice stops the audio, exits, and the port returns to the Dock's CAT.
3. After 1.5 s the phone releases the pipe and runs the hello sequence again.

If the user leaves CEC BT Voice on the radio with EXIT, the app also ends and CAT returns.

### 16.3 Frame format

```
A7 5C  type  len  payload[len]  sum
```

- sum = (type + len + all payload bytes) & FF.
- A receiver resynchronises on `A7 5C`. A frame with a bad sum is dropped.
- CEC BT Voice drops incoming frames with len > 64. The phone drops incoming frames with len > 72.
- Multi-byte fields are little-endian.

### 16.4 Phone to radio

| Type | Name | Payload | Radio action |
|---|---|---|---|
| 01 | HELLO | version (2) | Sends INFO, then STATUS |
| 02 | BYE | none | Ends CEC BT Voice; CAT returns |
| 03 | PING | none | Sends STATUS |
| 10 | FREQ | f10 u32 | Sets the selected VFO's receive frequency if the radio is not transmitting and the frequency is allowed; sends STATUS |
| 14 | RXAUD | 1 byte | Receive audio mode (below); sends STATUS |

RXAUD values:

| Value | Meaning |
|---|---|
| 0 | Off |
| 1 | Audio while the squelch is open |
| 2 | Always (monitor) |
| 3 | Test tone from the radio (1 kHz by default; the knob or UP/DOWN on the radio changes it 200..3000 Hz) |

Values above 3 are taken as 1. No audio is sent while the radio transmits.

The Android voice lab sends 01, 02, 03 and 14. It does not send 10.

### 16.5 Radio to phone

| Type | Name | Payload |
|---|---|---|
| 81 | INFO | See below |
| 90 | STATUS | 26 bytes, see below; every second, and after each command |
| A0 | RX audio | seq + Codec2 frames |
| 93 | TEXT | Text note. Handled by the phone (logged); CEC BT Voice 0.2 does not send it |

**INFO (81)**

| Offset | Size | Content |
|---|---|---|
| 0 | 1 | Protocol version: 2 |
| 1 | 1 | Codec: 2 = Codec2 |
| 2 | 2 | Codec2 mode: 2400 or 1600 |
| 4 | 1 | Frame duration, ms (20 for 2400, 40 for 1600) |
| 5 | 1 | Bytes per Codec2 frame (6 for 2400, 8 for 1600) |
| 6 | 1 | Codec2 frames per packet (8 for 2400, 4 for 1600) |
| 7 | ... | Identification text, not NUL-terminated: `CEC BT Voice 0.2 (Codec2 2400)` or `CEC BT Voice 0.2 (Codec2 1600)` |

INFO is sent again when the Codec2 mode changes (keys 1 / 2 on the radio). The phone accepts INFO only if byte
1 is 2, creates a decoder for the mode, and uses byte 5 as the frame size. Any mode other than 2400 or 3200
is decoded as 1600 by the phone's decoder.

**STATUS (90)**, 26 bytes

| Offset | Size | Content |
|---|---|---|
| 0 | 4 | Selected VFO receive frequency, f10 |
| 4 | 4 | Selected VFO transmit frequency, f10 |
| 8 | 1 | Selected VFO (0 = A, 1 = B) |
| 9 | 1 | 0 (not used) |
| 10 | 1 | S-meter 0..15 |
| 11 | 1 | Flags |
| 12 | 1 | Battery, 0.1 V |
| 13 | 1 | 0 |
| 14 | 12 | 0 (not used) |

Flags: bit 0 (1) squelch open, bit 1 (2) transmitting, bit 3 (8) receive audio requested (RXAUD not 0),
bit 5 (32) audio input running (streaming).

**RX audio (A0)**

| Offset | Size | Content |
|---|---|---|
| 0 | 1 | Sequence number, increases by 1 per packet, wraps at 255 |
| 1 | ... | frames-per-packet Codec2 frames, back to back |

The phone uses the sequence number to count lost packets.

### 16.6 Codec2 modes and packet layout

| Codec2 mode | Frame | Bytes per frame | Frames per packet | Audio per packet | A0 payload | Frame on the wire |
|---|---|---|---|---|---|---|
| 2400 (default) | 160 samples, 20 ms | 6 | 8 | 160 ms | 49 bytes | 54 bytes |
| 1600 | 320 samples, 40 ms | 8 | 4 | 160 ms | 33 bytes | 38 bytes |

Audio is 8000 Hz, mono, 16-bit PCM after decoding.

On the radio: the receiver audio is taken from the ADC at 9600 Hz, DC is removed, the signal is resampled to
8000 Hz, and 320 samples (40 ms) are encoded at a time. Full packets wait in a one-packet output buffer for
the pacing budget.

### 16.7 Pacing and timeouts

- CEC BT Voice limits its output to **400 B/s** with a token budget that allows up to 120 bytes of credit, so
  one audio packet and one STATUS can go back to back. Audio packets go before STATUS.
- If a new packet is ready while the previous one is still waiting, the new packet is dropped and counted.
- If the phone sends nothing for **10 s**, CEC BT Voice turns the receive audio off (the app keeps running).
  The phone sends PING every second, so this does not happen while the phone is connected.
- The phone shows "silent" if nothing is received for 4 s.
- The phone collects 0.5 s of audio before playback starts and buffers again after an underrun. The app
  describes the delay as about 1 s.

### 16.8 Examples

```
HELLO v2       A7 5C 01 01 02 04
BYE            A7 5C 02 00 02
PING           A7 5C 03 00 03
RXAUD squelch  A7 5C 14 01 01 16
RXAUD tone     A7 5C 14 01 03 18
FREQ 145.50000 A7 5C 10 04 F0 03 DE 00 E5      f10 = 14550000 = 00DE03F0 LE

INFO (2400)    A7 5C 81 25 02 02 60 09 14 06 08
               43 45 43 20 42 54 20 56 6F 69 63 65 20 30 2E 32 20 28 43 6F 64 65 63 32 20 32 34 30 30 29
               E3
```

---

## 17. Timing and throughput limits

| Limit | Value | Source |
|---|---|---|
| UART speed | 9600 Bd, about 960 B/s raw | Dock, app |
| BLE packet | 20 bytes | MTU 23 |
| Phone write pacing | One packet at a time, not faster than UART speed | App |
| Radio to phone throughput | About 450 B/s maximum; stalls above about 600 B/s | Measured 2026-12-17 |
| DB read piece | 64 bytes in the app; 256 maximum in the Dock | App, Dock |
| CAT partial frame | Dropped after 50 ms gap | Dock |
| DD partial block | Dropped after 1.5 s | Dock |
| DD quiet period | 3 s: only DB / DC executed | Dock |
| disk0 open file | Deleted after 30 s | Dock |
| BT Voice output | 400 B/s | CEC BT Voice |
| BT Voice phone silence | 10 s: audio off | CEC BT Voice |
| Install speed | About 1 minute per 20 KB | App |

---

## 18. Error handling

| Situation | Behaviour |
|---|---|
| No answer to DB read | Retry up to 3 times; then error "no answer from the radio" |
| DB reply with bad checksum or wrong start byte | Treated as no answer |
| DC reply `56` | Refused |
| DD answer `!` | Wait 300 ms, send the header again |
| DD status `43` | Wait 120 ms, retry |
| DD no answer or wrong seq | Wait 1.6 s, retry; up to 5 tries, then -1 |
| Job cancelled or failed | The app forgets the SPI window and discards input |
| BLE disconnected | Link state LOST; the voice lab stops |
| CAT hello fails | BYE frame, retry (section 3.3); then listen passively for HamClock |

---

## 19. Security considerations

- **No authentication.** The radio's Bluetooth module accepts a connection from any central in range and neither the module nor the
  Dock asks for a key. Whoever is connected can tune the radio, change its settings, delete apps and files and, with CAT command 08,
  transmit. Users **SHOULD** turn off Bluetooth, or **CAT on Bluetooth**, on the radio while it is not used.
- **No encryption.** The link carries the data in the clear, the receiver's audio and the position included.
- **Integrity.** SUM, CHK and the CRC find transmission errors. They are no protection against a sender with bad intentions. The Dock
  checks every address of an erase or program request against the app pool, and never writes to an installed package or outside the
  pool (section 14.3).
- **Untrusted input.** A client **SHOULD** treat names, texts and files read from the radio as untrusted data, and check the checksum of
  every package it installs.

---

## 20. Conformance

A client conforms to this specification when it follows every **MUST** and **MUST NOT** of the sections it implements. The sections
form these profiles:

| Profile | Sections |
|---|---|
| Control (required) | 2, 3, 4, 5, 7.1 |
| Data access | Control, 6, 7.2, 7.3, 8, 10, 12 |
| Transfer | Data access, 9, 11, 13, 14 |
| HamClock relay | 2, 15 |
| BT Voice | Control, 9.2, 9.3, 16 |

Known limits of the reference implementation (informative): CEC Remote 1.1 does not send BT Voice FREQ (10); it accepts TEXT (93),
which CEC BT Voice 0.2 does not send; its decoder also knows Codec2 3200, which CEC BT Voice 0.2 does not use.

---

## Appendix A. Reference algorithms

```c
/* DD blocks: CRC-16/XMODEM over op, len_lo, len_hi, seq and the payload; sent high byte first. crc("123456789") = 31C3 */
uint16_t crc16(uint16_t c, const uint8_t *d, size_t n)          /* start with c = 0 */
{
    while (n--) {
        c ^= (uint16_t)(*d++ << 8);
        for (int k = 0; k < 8; k++) c = (c & 0x8000) ? (uint16_t)(c << 1 ^ 0x1021) : (uint16_t)(c << 1);
    }
    return c;
}

/* DB replies: start with 02. BT Voice frames: start with type + len. DC requests: the sum of the first three bytes */
uint8_t sum8(uint8_t s, const uint8_t *d, size_t n) { while (n--) s = (uint8_t)(s + *d++); return s; }

/* HamClock lines: every byte between $ and * */
uint8_t xor8(const char *s, size_t n) { uint8_t x = 0; while (n--) x ^= (uint8_t)*s++; return x; }
```

## Appendix B. Verification

The main exchanges of sections 3 to 11, 14 and 16 were run on 2026-12-18 against the released Dock 1.8 firmware in the RT-950 emulator, on the
firmware's Bluetooth UART, with a client written from this document: identification, live status, CAT, DB / DC, clock, position,
reading the settings tree, the disk0 operations, installing and deleting a package with DD blocks, and a CEC BT Voice session from start to BYE. The
throughput figures of section 2 were measured on a real radio. The HamClock lines of section 15 were checked against the sources of
HamClock and of the app.

## Appendix C. Revision history

| Version | Date | Changes |
|---|---|---|
| 1.0 | 2026-12-18 | First published version |

---

Ian Lee, KD8CEC
