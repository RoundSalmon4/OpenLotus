# OpenLotus

A small Android app for ELK-BLEDOM style BLE LED strips. I built it because the stock
app is closed source and does not let you cycle a set of colors the way I wanted.

## What it does

- scan and connect to ELK, ELK~, CLK-, XSL- and "LED LIGHT STRIP" devices
- power on and off
- brightness and effect speed
- RGB sliders with a live preview
- a color wheel that updates the strip as you drag, and a plain color or mode
  stops any running sequence
- the 29 built in lighting modes, where the solid ones go through calibration
- color sequence player: add the current RGB color or off, give each step its own
  hold time (or set them all at once), choose Cut, Crossfade or Gradual between
  steps with a duration, tap a step to recolor it on the wheel, and the app
  alternates them for you
- editable quick colors, so the swatches are whatever colors you want, and a tap
  sets that color on the strip
- a calibrate tab that measures the strip's channel balance and dim curve once.
  The app then works backwards from the color you pick, so the swatch, the
  sequence and warm whites all come out the color you asked for, and it says when
  a channel cannot reach a value
- remembers your settings, quick colors and sequence between launches
- export and import settings as a JSON file, so a reinstall does not lose
  colors, sequence, timers or calibration
- pushes power, brightness and the last color or effect when it reconnects, so
  the strip comes back the way you left it
- remembers the last strip and reconnects to it, including after a dropped link
- clock sync and a timer tab that sets the strip's own on and off times, with a
  weekday repeat, so they fire while the phone is away
- a log tab that shows what the app sent, so you can troubleshoot without a cable

No internet permission. The app talks to the strip and nothing else.

## Status

Early, but the main frames are checked on real hardware. On an ELK-BLEDDM D7
the stock dialect worked for power, color, brightness, modes and speed, and the
legacy dialect worked too, so both are in. Plaintext frames were enough, no
encryption needed. The strip's own on/off timer was confirmed too, so the timer
tab stays. Details in docs/PROTOCOL.md.

Still out of the UI: pin order has no effect on this unit, and mic mode only
drives phone audio streaming. The old claim that the color temperature frame is
not a warm/cold control came from the community frame, which the stock app does
not use, so warm/cold needs a retest before it is written off. Laser controls are
untested.

## Build

CI runs the tests on every push and pull request through the `test` workflow.
Nothing is built as part of that check. The APK workflows are manual:

- `build debug` uploads a debug APK. The workflow caches the debug keystore, so
  successive debug builds share a signature and install over each other without
  wiping app data.
- `build release` uploads a release APK without tagging or publishing. It needs
  the release keystore secrets to be signed, so without them the APK is unsigned
  and has to be signed before installing.
- `release` creates the tag and the GitHub release. `build` only uploads the APK,
  `publish` also tags vX.Y.Z and attaches the APK.

Each APK workflow takes an optional `ref`, so you can build a pull request head
with `refs/pull/5/head` or a branch name. Leave it empty to build the branch you
picked when starting the run. The version lives in gradle/version.gradle.kts.

Locally you need JDK 17 and the Android SDK:

```
./gradlew :app:assembleDebug
```

The APK lands in app/build/outputs/apk/debug/.

## Notes

The strips have no firmware sequence mode as far as I could find, so the color
sequence is driven from the phone. Keep the app open while it runs.

## Credits

Protocol notes came from these projects:

- TheSylex/ELK-BLEDOM-bluetooth-led-strip-controller
- lorgan3/lotus-lantern-client
- SmartyDolla/Lotus-Lantern-GUI

## License

MIT
