package com.openlotus.app.color

import com.openlotus.protocol.Commands
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Per-channel strength and a dim curve that describe how the strip behaves, so
 * the app can work backwards from the color the user picked to the values to
 * send.
 *
 * A gain is how strong a strip channel is compared to the others. 1.0 is
 * neutral, values above 1 mean that channel runs hot and needs less drive.
 * The earlier version applied the gain in the same direction as the strip, so
 * tuning it moved colours further from what was picked, which is why warm
 * whites became unreachable. Now the gain is inverted on the way out, so a
 * picked colour is the colour the strip is asked to produce.
 *
 * Gamma shapes the dim end: 1.0 sends values straight, higher values darken low
 * levels. It is the strip's response, not a filter on the picked color.
 */
data class Calibration(
    val redGain: Float = 1f,
    val greenGain: Float = 1f,
    val blueGain: Float = 1f,
    val gamma: Float = 1f,
) {
    companion object {
        const val MIN_GAIN = 0.5f
        const val MAX_GAIN = 2.0f
        const val MIN_GAMMA = 0.5f
        const val MAX_GAMMA = 2.5f

        /**
         * Bumped when the meaning of the stored gains changes, so an old
         * calibration is not applied backwards. See SettingsStore.
         */
        const val MODEL = 2
    }

    val isIdentity: Boolean
        get() = redGain == 1f && greenGain == 1f && blueGain == 1f && gamma == 1f

    fun gain(channel: Int): Float = when (channel) {
        0 -> redGain.coerceIn(MIN_GAIN, MAX_GAIN)
        1 -> greenGain.coerceIn(MIN_GAIN, MAX_GAIN)
        else -> blueGain.coerceIn(MIN_GAIN, MAX_GAIN)
    }

    /**
     * Value to send for one channel so the strip produces [target].
     * Clamped to the byte the strip accepts; [isClipped] says when that bites.
     */
    fun drive(target: Int, gain: Float): Int {
        if (isIdentity) return target.coerceIn(0, 255)
        return (driveFraction(target, gain).coerceIn(0f, 1f) * 255f).roundToInt()
    }

    /**
     * The part of [target] the strip can actually produce. Equal to the target
     * unless the channel has to be driven past full to get there.
     */
    fun achieved(target: Int, gain: Float): Int {
        if (isIdentity) return target.coerceIn(0, 255)
        val lit = (driveFraction(target, gain).coerceIn(0f, 1f) * gain.coerceIn(MIN_GAIN, MAX_GAIN))
            .coerceIn(0f, 1f)
        return (lit.pow(1f / gamma.coerceIn(MIN_GAMMA, MAX_GAMMA)) * 255f).roundToInt()
    }

    /** True when [target] needs more drive than a channel can send. */
    fun isClipped(target: Int, gain: Float): Boolean =
        !isIdentity && driveFraction(target, gain) > 1.0001f

    private fun driveFraction(target: Int, gain: Float): Float {
        val t = target.coerceIn(0, 255) / 255f
        return t.pow(gamma.coerceIn(MIN_GAMMA, MAX_GAMMA)) / gain.coerceIn(MIN_GAIN, MAX_GAIN)
    }

    /** Highest value a channel can produce at full drive, for the UI note. */
    fun ceiling(gain: Float): Int {
        if (isIdentity) return 255
        val lit = gain.coerceIn(MIN_GAIN, MAX_GAIN).coerceIn(0f, 1f)
        return (lit.pow(1f / gamma.coerceIn(MIN_GAMMA, MAX_GAMMA)) * 255f).roundToInt()
    }
}

/**
 * The live calibration. Loaded from settings at startup and updated when the
 * wizard saves, so the UI, the sequence player and the previews all read the
 * same correction without threading it through every call.
 */
object ColorCal {
    @Volatile
    var current: Calibration = Calibration()

    /** Values to put on the wire for a picked color. */
    fun drive(red: Int, green: Int, blue: Int): Triple<Int, Int, Int> {
        val cal = current
        if (cal.isIdentity) return Triple(red, green, blue)
        return Triple(
            cal.drive(red, cal.redGain),
            cal.drive(green, cal.greenGain),
            cal.drive(blue, cal.blueGain),
        )
    }

    /** What the strip will actually show, after clipping, for a picked color. */
    fun achieved(red: Int, green: Int, blue: Int): Triple<Int, Int, Int> {
        val cal = current
        if (cal.isIdentity) return Triple(red, green, blue)
        return Triple(
            cal.achieved(red, cal.redGain),
            cal.achieved(green, cal.greenGain),
            cal.achieved(blue, cal.blueGain),
        )
    }

    fun packed(red: Int, green: Int, blue: Int): Int {
        val (r, g, b) = achieved(red, green, blue)
        // Opaque alpha is required: Compose Color(Int) treats the value as ARGB,
        // so a bare 0xRRGGBB came out fully transparent and every swatch vanished.
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun packed(argb: Int): Int =
        packed((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF)

    /** Drive values packed, for logging and frames. */
    fun drivePacked(red: Int, green: Int, blue: Int): Int {
        val (r, g, b) = drive(red, green, blue)
        return (r shl 16) or (g shl 8) or b
    }

    /**
     * Channels the current calibration cannot reach at [target], in display
     * order. Empty means the strip can show the color as picked.
     */
    fun clippedChannels(red: Int, green: Int, blue: Int): List<String> {
        val cal = current
        if (cal.isIdentity) return emptyList()
        val names = listOf("red", "green", "blue")
        val values = listOf(red, green, blue)
        val gains = listOf(cal.redGain, cal.greenGain, cal.blueGain)
        return names.filterIndexed { i, _ -> cal.isClipped(values[i], gains[i]) }
    }

    fun frame(red: Int, green: Int, blue: Int): ByteArray {
        val (r, g, b) = drive(red, green, blue)
        return Commands.color(r, g, b)
    }
}
