# OpenLotus

A small Android app for ELK-BLEDOM style BLE LED strips. I built it because the stock
app is closed source and does not let you cycle a set of colors the way I wanted.

Requires Android 8.0 (API 26) or newer and a phone with Bluetooth LE.

## What it does

- scan and connect to ELK, ELK~, ELK_, CLK-, XSL- and "LED LIGHT STRIP" devices
- bottom navigation with Lights, Color, Sequence, Timers and More
- power, brightness and effect speed
- a color screen with a large swatch, a hue, saturation and brightness picker, RGB
  sliders and quick colors; the swatch shows the color the strip can actually reach
- the 29 built-in lighting modes. Solid ones are sent as calibrated color, animated
  ones run inside the strip
- color sequence player: add the current color or off, give each step a hold from
  0.1 seconds to 60 seconds, choose Cut, Crossfade or Gradual between steps with a
  duration up to 3 seconds, and select a step to recolor, change or remove it
- calibration that measures the strip's channel balance and dim curve, then works
  backwards from the color you pick. It offers test levels and a closest-match
  option, and warns when a channel cannot reach the value you chose
- two on/off timers with a weekday repeat, stored and run by the strip, with a
  status card per timer and a readback check
- the strip clock syncs automatically on connect and when the app returns to the
  foreground, and whenever timers are sent
- connection handling: keepalive reads, a write queue with backoff, automatic
  reconnect that never gives up, a manual disconnect that stays disconnected, and
  Reconnect last strip
- settings, quick colors, sequence and timers persist between launches, and can be
  exported and imported as a JSON file
- a two-channel test for receivers with two driven outputs, to see whether two
  strips can show different colors
- a log screen with every frame the app sent

No internet permission. The app talks to the strip and nothing else.

## What works without the app

Once a feature has been set, the strip keeps it. The phone does not need to stay
connected unless the table says so.

| Feature | With the phone away | Needs the app connected |
| --- | --- | --- |
| Power on or off | Stays as last set, and the strip's own timer can still change it | To toggle power |
| Brightness | Stays as last set | To change brightness |
| Solid color | Stays on the last color sent | To pick or change a color |
| Built-in effects | Keep running in the strip's firmware | To start or change an effect |
| Effect speed | Stays as last set, and running effects keep using it | To change speed |
| On and off timers | Fire from the strip's own clock with the phone away | To set, edit or check them |
| Strip clock | Keeps running, and drifts over time | To sync it accurately |
| Color sequence | No. It is driven from the phone and pauses while the link is down | Always, for the whole run |
| Calibration | No. It is applied by the app before each frame | For any corrected color |
| Quick colors and backup | App data only | Always |
| Two-channel test | No | Always |
| Music or mic rhythm | Not implemented here | Not implemented here |

Two things follow from this and are worth knowing:

- The strip does not report its current color. When the app reconnects it pushes the
  saved color, brightness and power, rather than reading what the strip is showing.
- A sequence stops if the app is killed. The strip then stays on the last frame the
  sequence sent, not on the color from the Color screen.

## Status

Early, but the main frames are checked on real hardware. On an ELK-BLEDDM D7 the
stock dialect worked for power, color, brightness, modes and speed, and the legacy
dialect worked too, so both are in. Plaintext frames were enough, no encryption
needed. The strip's own on/off timers were confirmed, so the timer screen stays.
Details in docs/PROTOCOL.md.

The command values, payloads and frame builder were also checked against the stock
app, LotusLampX 5.22.07, with REA and JADX. The connected frames this app sends for
power, color, brightness, mode, clock and the on/off timers match the stock app byte
for byte.

Still open or unverified:

- warm and cold white were tested with the community frame, which the stock app does
  not use, so they need a retest with the stock frame before being written off
- pin order has no effect on this unit
- mic mode in the stock app is phone audio streaming, not a microphone on the strip,
  and this app does not implement music or mic rhythm yet
- laser controls are untested
- the two-channel lamp selector is implemented as a test only. It needs a receiver
  with two separately driven outputs, and that is not confirmed on this unit
- the higher mode blocks (0x9D and up, 0xC1 and up, 0xE1 and up) are unverified
- there is no runtime capture of the stock app against this strip. Everything beyond
  the hardware checks above is static evidence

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

## Credits

Protocol notes came from these projects:

- TheSylex/ELK-BLEDOM-bluetooth-led-strip-controller
- lorgan3/lotus-lantern-client
- SmartyDolla/Lotus-Lantern-GUI

## License

MIT
