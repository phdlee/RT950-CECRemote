# Third-party notices

## Codec2

| | |
|---|---|
| Location | `codec2/` |
| Version | 1.2.0, with changes |
| Copyright | David Rowe and the Codec2 contributors; each file names its authors |
| Licence | GNU Lesser General Public License, version 2.1: [codec2/COPYING](codec2/COPYING) |
| Original | https://github.com/drowe67/codec2 |

CEC Remote uses Codec2 as a shared library, `libc2jni.so`, which is built from `codec2/` and the small JNI interface
`android/app/src/main/jni/c2jni.c`. To use the app with a changed Codec2, change `codec2/` and build the app again
([docs/BUILDING.md](docs/BUILDING.md)).

**Changes.** The folder holds only the files the speech codec needs. For the radio app CEC BT Voice, which uses the same files, a build option
`C2_EMBED` was added in 2026: no heap, one shared scratch memory, constant FFT tables. The added files are `c2alloc.c`, `c2embed.h` and
`c2twid.c`; the changed places in the other files are marked with `C2_EMBED`. The Android app is built without this option.

## KISS FFT

| | |
|---|---|
| Location | `codec2/kiss_fft.c`, `codec2/kiss_fftr.c`, `codec2/_kiss_fft_guts.h`, `codec2/kiss_fft.h`, `codec2/kiss_fftr.h` |
| Copyright | (c) 2003-2010, Mark Borgerding |
| Licence | BSD, 3 clauses: the text is at the top of `codec2/kiss_fft.c` |

## Kotlin standard library

Part of the APK. Copyright JetBrains s.r.o. and Kotlin Programming Language contributors, Apache License 2.0
(https://www.apache.org/licenses/LICENSE-2.0).

## Gradle wrapper

`android/gradlew`, `android/gradlew.bat`, `android/gradle/wrapper/`. Copyright the original authors, Apache License 2.0.

## Data services

The app reads public data of these services when the user uses the functions that need it ([docs/PRIVACY.md](docs/PRIVACY.md)): NOAA Space
Weather Prediction Center, N0NBH (hamqsl.com), HamQTH, Parks on the Air, ARRL, WA7BNM Contest Calendar. The data belong to their owners.
