# Halo: notes for agents

See [README.md](README.md) for what Halo is and how it works. This file covers what the code alone doesn't tell you.

## Build and test

```bash
export JAVA_HOME=<JDK 17>
./gradlew testDebugUnitTest assembleRelease
```

- Needs the NDK version set in `app/build.gradle.kts`.
- Unit tests cover layout, black bars, colour and retry timing. They don't cover capture: that needs a real TV.

## Rules for the capture tool

MediaTek's capture service has 32 slots. A slot is freed only when the tool closes it; the service doesn't clean up
after a client that died. When they run out, every capture fails with `INVALID_CAPTURE_ID` until the TV restarts.

- Never kill the capture tool while it streams. Close its pipe and let it exit.
- Never close slots from outside to recover. A TV froze right after that and had to be unplugged. Restart it instead.
- Keep pauses between retries when capture fails.

## Testing on a TV

- Ask before installing: it restarts Halo and the lights go out for a few seconds.
- After changing how capture starts or stops, restart Halo about five times and read the slot each time. It must not
  climb:

  ```bash
  adb logcat -d | grep "CaptureCmd_Open.*s32CaptureId = 0x" | tail -1
  ```

- Edge depth, LED counts and standby also restart capture.

## Colour and brightness

- Frames are B, G, R, A and full range (black 0, white 255).
- WLED can skip its own gamma for live data, so Halo applies gamma 2.2. A softer curve makes dark scenes glow.
- Brightness above 100% multiplies after gamma, so black stays off. A colour that is too bright is scaled down as a
  whole to keep its hue.
- WLED's auto-white mode on RGBW strips can make whites look yellow. Its power limit can dim bright scenes.

## Black bars

Each side is measured separately: some players (Stremio) leave a bar only at the top. Opposite sides may differ by 8%
at most, so a black sky isn't taken for a bar.

A bar must be black and end in a straight, mostly lit edge. Dark scenes and subtitles inside a bar have no such edge, so
they don't change the bars.
