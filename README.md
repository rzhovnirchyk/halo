# Halo

Ambient light for MediaTek Google TVs, driving a WLED strip. No camera: the picture comes from the TV's own
capture tool.

<img src="docs/picture.png" width="49%"> <img src="docs/strip.png" width="49%">

## Which TVs

It needs a Google TV or Android TV on a MediaTek chip that ships MediaTek's capture tool. Check with:

```bash
adb shell ls /vendor/bin/CaptureCmd.bin
```

- **Tested:** Hisense 65" Google TV, Android 14.
- **Likely:** Hisense, TCL, Xiaomi and Toshiba Google TV / Android TV models from about 2021 on, which mostly use
  MediaTek chips. Some Sony Bravia and Sharp models use MediaTek too.
- **Won't work:** TVs that don't run Android (Samsung Tizen, LG webOS, Roku, Hisense VIDAA) and
  Android TVs on other chips (Nvidia Shield, Amlogic or Realtek boxes).

## How it works

- The app connects to the TV's own ADB (127.0.0.1:5555) and starts `Grabber` as the shell user.
- `Grabber` runs an unmodified copy of `/vendor/bin/CaptureCmd.bin` with `libhalocap.so` preloaded. The library
  hooks the capture HAL calls by symbol name and streams 128x72 frames back over a pipe. If that fails it falls
  back to running the tool once per frame.
- Each frame is turned into one colour per LED (black bars and subtitles left out) and sent to the app.
- The app eases the colours and sends them to WLED over DDP at 60 fps.

## Setup

1. Turn on Developer options and USB debugging on the TV.
2. Install the APK, open Halo and allow the USB debugging prompt (tick "Always allow").
3. Choose the WLED controller, set the LEDs per side, where the strip starts and its direction.
4. Use "Side test" to check the layout.

## Build

```bash
./gradlew assembleRelease
```

Needs JDK 17 and the Android NDK (29).

## License

[PolyForm Noncommercial 1.0.0](LICENSE.md). Free for personal and other noncommercial use, including changes.
Commercial use or sale is not allowed.
