# Building CEC Remote

## Tools

| Tool | Version |
|---|---|
| JDK | 17 or newer, up to what Gradle 8.13 supports |
| Android SDK platform | 35 |
| Android SDK build tools | 35.0.1 |
| Android NDK | 29.0.14206865 |
| Gradle, Android Gradle plugin, Kotlin | 8.13, 8.13.2, 2.0.21 (the wrapper downloads them) |

Install the SDK parts with Android Studio (**SDK Manager > SDK Tools > Show package details**) or on the command line:

```
sdkmanager "platforms;android-35" "build-tools;35.0.1" "ndk;29.0.14206865"
```

## Build

Keep `android/` and `codec2/` side by side: the native part is built from `codec2/`.

Android Studio: open the folder `android/`. On the command line, with `ANDROID_HOME` set to the SDK:

```
cd android
./gradlew assembleDebug
```

The APK is `android/app/build/outputs/apk/debug/app-debug.apk`. Install it with `adb install`.

Every push is built by [GitHub Actions](../.github/workflows/build.yml); the debug APK is attached to each run.

## Release build and signing

Without a key, `./gradlew assembleRelease` makes an unsigned APK. To sign with your own key, create `android/release/keystore.properties`:

```
storeFile=../release/your.jks
storePassword=...
keyAlias=...
keyPassword=...
```

`storeFile` is relative to `android/app/`. The folder `android/release/` is in `.gitignore`: never commit a key. The key of the official releases is not part of this
repository.

## Source overview

| File (`android/app/src/main/java/com/cec/bleremote/`) | Content | Specification |
|---|---|---|
| `Ble.kt` | The Bluetooth LE link as a byte pipe | 2 |
| `Link.kt` | One worker for all radio jobs, hello, status polling | 3 |
| `Dock.kt` | CAT, DB / DC, DD blocks, apps, disk0, settings tree | 4 to 14 |
| `HamClock.kt` | The HamClock data relay and its data sources | 15 |
| `VoicePage.kt`, `Codec2.kt` | Voice lab, decoder interface | 16 |
| `Models.kt` | Package header, QSO record, memory channel, SSTV picture, HF forecast | 9, 12, 13 |
| `Auto.kt` | The automatic functions of the Setup page | |
| `MainActivity.kt`, `*Page.kt`, `Ui.kt`, `Dial.kt` | User interface | |

A change of the protocol needs a change of [PROTOCOL.md](PROTOCOL.md) in the same commit.
