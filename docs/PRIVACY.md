# Permissions, data and network access

For CEC Remote 1.1.

CEC Remote has no account, no advertising, no analytics and no server of its own. It sends nothing about you, your phone or your radio to its
author.

## Permissions

| Permission | Why |
|---|---|
| Nearby devices (`BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`), Android 12 and newer | Find the radio and connect. Declared as not used for location |
| Location (`ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`) | Send the phone's position to the radio when you ask for it, and as the place for the HF forecast when the radio has no position. On Android 8 to 11 the system also needs it for the Bluetooth search |
| Internet | The services below |

The camera is used through the phone's own camera app. Files are opened and saved through the Android file dialog.

## Network access

| When | Server | What |
|---|---|---|
| You open the App Store page | phdlee.github.io | Catalogue, the package you install |
| You get the HF forecast, or it is renewed automatically | services.swpc.noaa.gov | 27-day outlook |
| HamClock on the radio asks for data | services.swpc.noaa.gov, www.hamqsl.com, www.hamqth.com, api.pota.app, www.arrl.org, www.contestcalendar.com | Space weather, DX spots, POTA spots, news, contests |

These are plain downloads over HTTPS. Neither your position nor your call sign is sent; the calculation with your position is made on the phone. As with any
web page, the server sees the phone's IP address. The automatic functions are off until you turn them on in **Setup**, except finding the radio.

## Data on the phone

The app keeps, in its private storage: the Bluetooth address and name of the last radio, your settings, the list of the radio's apps, the memory channels you
read, and downloaded SSTV pictures. They are not part of Android backups. Uninstalling the app deletes them. Files you export are yours to keep or delete.

## Over the air

The Bluetooth link between phone and radio is neither encrypted nor protected by a password:
[security considerations](PROTOCOL.md#19-security-considerations).
