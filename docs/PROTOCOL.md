# Protocol notes

Everything here was checked against the stock app and the public ELK-BLEDOM
write ups. Values are raw bytes.

## Hardware check

Tested against an ELK-BLEDDM D7 on 2026-10-19. The stock dialect worked for
power, color, brightness, modes and speed. The legacy dialect also worked for
power and color, so this strip accepts both. Frames went out as plaintext 9 byte
frames and the encrypted path was not needed. The strip exposes a read and
notify characteristic at `0000fff4` that sends `12 13 14` on connect and then
stays quiet.

A second session in a dark room confirmed the timer and mapped the rest. The
timer fires to the minute. Pin order did nothing on this unit. The mic command
only switched phone audio streaming and the unit has no microphone of its own.
The warm/cold observation from that session used the community frame that is now
known to be wrong, so it needs a retest with `7E 07 05 02 <warm> <cold> FF 00 EF`
before it is written off.

The command values, payloads, timer format and frame builder in this document
were checked against the stock app `LotusLampX_V5.22.07.apk`
(`com.szelk.ledlamppro`, version code 434) with REA and JADX. That is static
evidence: it shows what the stock app sends, not what this strip accepts.
Anything not exercised on the unit stays unverified.


Rapid writes were steady: 250 color frames at a 20ms target were all accepted,
with the stack throttling to about 28ms per frame. The app dwell range is 100 to
3000ms, so a firmware side queue is not needed. The app still queues writes on
its side: on a real device a faster feed (dragging the color wheel) could catch a
write mid flight and get status 201, which means the stack is busy. One write at
a time with a short retry clears that up.

## GATT

- service `0000fff0-0000-1000-8000-00805f9b34fb`
- write characteristic `0000fff3-0000-1000-8000-00805f9b34fb`

Writes go out as write without response when the characteristic supports it.
The stock app requests an MTU of 63 after service discovery.

## Readback

There is a notify characteristic at `0000fff4-0000-1000-8000-00805f9b34fb`. On
connect it sends `12 13 14` once and then goes quiet; it did not react to any
command. The stock app reads timers back by reading the command characteristic
`0000fff3` and parsing the same `7E 08 82 ...` frame, so a read there does return
state. Whether the current color is readable that way is not confirmed on this
unit. The app now subscribes to the notify side and logs the keepalive read
bytes, so a capture can settle it. Do not build color calibration on a readback
until that is seen.

## Frame

The connected path builds one 9 byte frame (`E1Achieve` in the stock app):

```
0x7E | len | cmd | p1 | p2 | p3 | p4 | p5 | 0xEF
```

`len` is a fixed per command constant (`protocolLen(cmd)`), not the payload size and
not a checksum. The payload fills positions 3 to 7, unused slots stay `0xFF`, and
position 7 is `0x00` when unused. So color is `7E 07 05 03 r g b 10 EF`, exactly
what the stock app sends and what this app sends.

Multi timer commands 0x89 and 0x8a use a different builder (`E1TimerAchieve`), with
the command at byte 1 and no length byte:

```
0x7E | cmd | params... | 0x00 | 0xEF
```

Other instruction sets exist for other products (`E2Achieve` is
`8E len cmd params`, `E3Achieve` is `2E cmd ... 2F`). This strip uses E1.
When a device is marked encrypted, the stock app encrypts only `ON_OFF`, `MODE`
and `BRIGHTNESS`; the tested unit never needed that path.


## Commands

Command values come from the stock app's `AppConstant.ElkCMD` enum. Sub command is
the first payload byte for the `COLOR` and `MODE` families.

| Action | Frame |
| --- | --- |
| power on | `7E 04 04 01 00 01 FF 00 EF` |
| power off | `7E 04 04 00 00 00 FF 00 EF` |
| brightness | `7E 04 01 <0-100> <lamp type> FF FF 00 EF` |
| speed | `7E 04 02 <0-100> FF FF FF 00 EF` |
| color | `7E 07 05 03 <r> <g> <b> 10 EF` |
| color from music | `7E 07 05 03 <r> <g> <b> 20 EF` |
| warm and cold white | `7E 07 05 02 <warm> <cold> FF 00 EF` |
| single color / monochrome | `7E 07 05 01 <value> FF FF 00 EF` |
| mode | `7E 05 03 <0x80..> 03 FF FF 00 EF` |
| mic rhythm mode | `7E 05 03 <0x80..0x83> 04 FF FF 00 EF` |
| music rhythm mode | `7E 05 03 <0x80..0x83> 05 FF FF 00 EF` |
| pin order | `7E 06 81 <r pin> <g pin> <b pin> FF 00 EF` |
| mic sensitivity | `7E 04 06 <0-100> FF FF FF 00 EF` |
| mic on/off | `7E 04 07 <0 or 1> FF FF FF 00 EF` |
| clock | `7E 07 83 <h> <m> <s> <weekday, 0=Sun> FF EF` |
| timer on/off | `7E 08 82 <h> <m> <s> <0 on, 1 off> <weekdays> EF` |
| multi timer read | `7E 8A 00 00 EF` |
| multi timer set | `7E 89 <6 slots of 8 bytes> 06 00 EF` |

Lamp type values: 0 all, 1 RGB, 2 white, 3 color temperature, 4 laser.

The stock app sends `0xFF` in the third byte of the power frame where this app
sends `0x01`. Both are accepted by the tested strip.

Warm/cold and single color were previously documented from community write ups as
`7E 06 05 02 ... 08 EF` and `7E 05 05 01 ... 08 EF`. The stock app uses the
standard 9 byte builder above instead. The earlier hardware check of warm/cold used
the community frame, so its conclusion that the command is not a warm/cold balance
is not reliable and needs a retest with this frame.

## Modes

There are 54 mode values in the stock enum. This strip answered the first 29,
`0x80` to `0x9C`. Index 0 to 6 are the static colors (red, blue, green, cyan,
yellow, purple, white). Index 7 onward are the dynamic effects: jump, cross fade,
gradual change and strobe, in that order, ending with white strobe at `0x9C`. The
stock app also defines sunrise and sunset at `0x9D` and `0x9E`, working and reading
at `0xE1` and `0xE2`, cool/warm gradients at `0xE3` to `0xE8`, and a BLEDOMB block
at `0xC1` to `0xC5`. None of those are confirmed on this strip.

## Rhythm

Rhythm runs inside the strip for mic sources, and the phone supplies audio-tagged
colors for the music source. The stock app's own guide names three sources: device
mic, phone mic and music.

- rhythm mode values: `0x80` seven color gradient, `0x81` monochrome gradient,
  `0x82` seven color strobe, `0x83` seven color flash
- mode sub command `4` selects the mic source, `5` selects the music source
- sensitivity is `7E 04 06 <value> FF FF FF 00 EF`
- the app can stream colors with the audio flag (`0x20` instead of `0x10`) while
  a rhythm mode is active

## Multi timer

The stock app supports up to 6 schedules on this family, sent with the timer
builder. Each slot is 8 bytes:

```
weekday mask + enable | hour | minute | function | instruction1 | instruction2 | instruction3 | lights
```

`lights` is `0xFF` when unset. The last payload byte is the slot count (`06`). A
read is `7E 8A 00 00 EF`; the reply carries six slots starting at byte 2.

The `function` and instruction fields select what the timer does. The stock app
uses `function = 10` with the two-line lamp type in `instruction1`. The exact
values this strip expects for a plain on/off schedule are not confirmed.

## Legacy dialect

The community write ups use `0x00` in byte 1 instead of the values above:

- power on `7E 00 04 F0 00 01 FF 00 EF`
- power off `7E 00 04 00 00 00 FF 00 EF`
- color `7E 00 05 03 <r> <g> <b> 00 EF`
- brightness `7E 00 01 <0-100> 00 00 00 00 EF`
- mode `7E 00 03 <code> 03 00 00 00 EF`
- speed `7E 00 02 <0-100> 00 00 00 00 EF`

The protocol module keeps both sets. The tested strip accepted both, so the
stock set is the default and the legacy set stays as a fallback for other units.

## Sequences

I could not find a firmware command for a timed multi color sequence. The stock
app stores a custom palette and animates colors from the phone, so OpenLotus
does the same: a static color frame is written every dwell interval.

## Timer

The strip keeps two daily timers, one to turn on and one to turn off. Each is the
frame `7E 08 82 <h> <m> <s> <mode> <weekdays> EF`, where mode is 0 for the on
timer and 1 for the off timer. The weekdays byte is a bitmask: bit 0 is Monday
through bit 6 is Sunday, and bit 7 is the enable flag, so `0x80` means the timer
is set but off. The strip fires against its own clock, so the clock frame has to
go first. That clock's weekday byte is 0 for Sunday through 6 for Saturday, the
same as the stock app's `Time.weekDay`.

This came from the stock app's `TimingFragment`, which also reads the timers back
by reading the command characteristic and parsing the same `7E 08 82 ...` frame.
The stock app also has the 6 slot multi timer above, used by this ELK family in
its own code. This app still uses the two single timers because multi timer
support has not been exercised on this strip.

The stock app spaces timer writes: `deviceSetTimingArray` sends the clock, waits a
second, then posts each timer one second apart (`i * 1000 ms`). Writing the on
timer and off timer back to back let the strip keep only the second one, so the
off timer stuck and the on timer never fired when the phone was away. The app now
uses the same spacing, a second between the clock and timers and between each
timer frame.

Confirmed on hardware: an on timer and an off timer both fired to the minute. The
individual weekday bits are still unverified, the test used every day.

## Encrypted variant

The stock app has a second path for devices whose advertised name contains
`ELK-*`. Frames go out as a 21 byte encrypted packet and only some commands are
encrypted. Not implemented here yet. The tested strip did not need it, plaintext
frames were accepted.
