# CEC Remote user guide

For CEC Remote 1.1 and the Dock firmware 1.8.

## 1. Install

1. Download the APK from the [latest release](https://github.com/phdlee/RT950-CECRemote/releases/latest) on the phone.
2. Open it. Android asks once whether the browser or file manager may install apps.
3. To check the file, compare its SHA-256 with the one in the release notes. Every official APK is signed with the certificate

   `70ad9abb43d6b1be66740dd6e07121dad97141bf8ea8ed6d47d158e0803edf06` (SHA-256)

An update is installed over the old version; the app's settings stay. An APK you built yourself has another signature: uninstall
the official one first.

## 2. Prepare the radio

| Setting | Value |
|---|---|
| Bluetooth | on |
| CAT on Bluetooth | on |
| APRS TNC | not on Bluetooth |

Only one thing can use the radio's Bluetooth at a time. Close radio apps that use it, except HamClock (section 7) and CEC BT Voice
(section 8).

## 3. Connect

1. Tap **Connect** at the top right and allow the permission Android asks for.
2. Choose the radio. Its module is called `walkie-talkie` and is at the top of the list, in green. Do not pair it in the Android settings.
3. After a few seconds the frequency appears.

From then on the app finds this radio by itself when it is opened (**Setup > Find the radio and connect**). To disconnect, tap the same place.

## 4. The pages

The bar at the bottom scrolls sideways.

**Radio.** Turn the dial or use the arrows to tune by the chosen step; tap the frequency or **Enter** to type one. **A / B** changes the VFO. The
radio takes frequency and mode only while it shows its main screen.

**Memory.** Choose a zone and tap **Read from radio**. The channels stay on the phone, so they can be read later without the radio. **Export CSV**
saves them. Channels cannot be changed from the phone.

**Radio Setup.** The radio's settings menu. A change works as if it were made on the radio, and the radio saves it. Some items open on
the radio's screen.

**Apps.** Tap an app to start, stop or delete it. **App Store** shows the apps of the CEC App Store, **.cpk file** installs a package from the phone.
An update keeps the app's settings and data. Installing takes about 1 minute for 20 KB. Keep the phone near the radio meanwhile. If the link breaks, the
radio does not keep a half app: install it again.

**Disk.** The files of disk0. **Photo** and **Camera** make a picture for the radio's SSTV app: crop it, then send it. Received SSTV pictures can be saved to the
phone as PNG.

**More.** Clock and position, QSO log, HF forecast, voice lab, logs.

A long transfer shows its progress at the top, with **Stop** beside it.

## 5. Clock, position and QSO log

- **Clock & position > Set from the phone** sets the radio's clock, **Send the phone's GPS position** stores the position in the radio.
- **QSO log > Read** gets the contacts logged on the radio. **ADIF** saves them for a logging program. **Clear** removes them from the radio: save
  the ADIF file first.

## 6. HF forecast

**Get the outlook and send it** downloads NOAA's 27-day outlook, calculates the band conditions for the radio's position and sends them to the radio. It is a
planning aid, not a measurement. The radio can take about a minute to take it over.

## 7. HamClock

With **Setup > Send HamClock data** on, the phone supplies the HamClock app on the radio with its data, if *Relay link* in HamClock is set to
Bluetooth. The app looks for HamClock about once a minute. While HamClock uses the link, the other pages cannot talk to the radio.

## 8. Voice lab

The voice lab plays the radio's receiver audio on the phone. It is an experiment: the sound is Codec2 at 2400 or 1600 bit/s and about one second
late. It needs the app **CEC BT Voice** on the radio.

| Button | Audio |
|---|---|
| SQL | while the squelch is open |
| ALL | always |
| TONE | a test tone from the radio |
| OFF | none |

**Stop** ends CEC BT Voice on the radio, and the other pages work again.

## 9. If something does not work

| What you see | What to do |
|---|---|
| The radio is not in the list | Turn its Bluetooth off and on. Check that no other phone is connected to it. On Android 8 to 11 turn on the phone's location: Android needs it for the search |
| The radio does not answer CAT | Check **CAT on Bluetooth** and the APRS TNC. Close a radio app that uses Bluetooth |
| Connecting fails the first time | The app tries again by itself. If it still fails, turn the phone's Bluetooth off and on |
| Frequency or mode does not change | Go to the main screen on the radio |
| "no free space" while installing | Delete an app you do not need |
| "CEC BT Voice is not installed" | Install its `.cpk` file on the page Apps |

When you report a problem, add the text of **More > Logs** (button **Save**). The log contains the Bluetooth address of your radio: remove it
if you do not want to publish it.
