# CEC Remote

**The RT-950 Pro from an Android phone, over the radio's own Bluetooth.**

[![Build](https://github.com/phdlee/RT950-CECRemote/actions/workflows/build.yml/badge.svg)](https://github.com/phdlee/RT950-CECRemote/actions/workflows/build.yml)

CEC Remote is an Android app for the Radtel RT-950 Pro with the **Dock** firmware. It talks to the radio through the Bluetooth LE module
that is built into the radio. No cable, no adapter, no programming session and no restart of the radio are needed.

| | |
|---|---|
| **Download** | [Latest release](https://github.com/phdlee/RT950-CECRemote/releases/latest) (APK, Android 8.0 or newer) |
| **Protocol** | [CEC Remote Protocol Specification 1.0](docs/PROTOCOL.md) |
| **Using the app** | [User guide](docs/USER_GUIDE.md) |
| **Building it** | [Build instructions](docs/BUILDING.md) |
| **Privacy** | [Permissions, data and network access](docs/PRIVACY.md) |
| **Changes** | [Changelog](CHANGELOG.md) |

## Features

| Page | What it does |
|---|---|
| Radio | Frequency, mode, VFO A/B, S-meter, squelch and transmit state, live. Tune with the dial, in steps or with the keypad |
| Memory | Reads the memory channels zone by zone, exports them as CSV |
| Radio Setup | The radio's own settings menu on the phone |
| Apps | Lists, starts, stops and deletes the apps on the radio; installs them from the [CEC App Store](https://phdlee.github.io/RT950-AppStore/) or from a `.cpk` file |
| Disk | The files of the radio's disk0: download, upload, delete. SSTV pictures as a gallery, photos from the phone as SSTV pictures |
| Setup | What the app does by itself: find the radio and connect, send the time, renew the HF forecast, supply HamClock with data, start HamClock Light |
| More | Clock and position, QSO log with ADIF export, the NOAA 27-day HF forecast, voice lab, logs |

CEC Remote does not transmit: it has no PTT and sends no microphone audio.

## Requirements

- A phone or tablet with Android 8.0 (API 26) or newer and Bluetooth LE.
- An RT-950 Pro with the Dock firmware, version 1.8 or newer.
- On the radio: Bluetooth on, **CAT on Bluetooth** on, the APRS TNC not on Bluetooth.
- For the voice lab only: the app **CEC BT Voice** on the radio.

## Quick start

1. Install the APK from the [latest release](https://github.com/phdlee/RT950-CECRemote/releases/latest).
2. Turn on Bluetooth and **CAT on Bluetooth** on the radio.
3. Open CEC Remote, tap **Connect** and choose the radio. Its module is called `walkie-talkie`. Pairing in the Android settings is not needed.

The radio's Bluetooth has no password. Please read the [security considerations](docs/PROTOCOL.md#19-security-considerations).

## The protocol

Everything CEC Remote does is specified in [docs/PROTOCOL.md](docs/PROTOCOL.md), so that other programs and devices can talk to the radio
as well: the Bluetooth LE link, FT-817 compatible CAT, the CEC extensions, the block transfer, the HamClock data relay and the voice stream.
The examples of the document were checked against the released Dock firmware.

## Repository

```
android/     the Android project (Kotlin; no libraries besides the Kotlin runtime)
codec2/      Codec2, the speech codec of the voice lab (LGPL-2.1)
docs/        the protocol specification and the manuals
```

## Related projects

- [RT950-DockSDK](https://github.com/phdlee/RT950-DockSDK): write your own apps for the Dock firmware
- [RT950-AppStore](https://github.com/phdlee/RT950-AppStore): the CEC App Store

## Licence

Copyright (C) 2026 Ian Lee, KD8CEC. The licence for the source code of CEC Remote has not been decided yet and will be announced in this
repository. Until then no licence is granted beyond what the GitHub terms of service provide.

Codec2 in `codec2/` is the work of David Rowe and others and is licensed under the GNU Lesser General Public License, version 2.1. See
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

CEC Remote is an independent project. It is not made, approved or supported by Radtel or Yaesu. All product names belong to their owners.
