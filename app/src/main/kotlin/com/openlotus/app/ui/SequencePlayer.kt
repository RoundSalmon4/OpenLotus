package com.openlotus.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.openlotus.app.color.ColorCal
import com.openlotus.app.log.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** One step of a sequence: a color and how long to hold it. */
data class SequenceStep(val color: Int, val dwellMs: Long)

/** How one sequence color changes into the next. */
enum class Transition {
    CUT,
    CROSSFADE,
    GRADUAL,
    ;

    val label: String
        get() = when (this) {
            CUT -> "Cut"
            CROSSFADE -> "Crossfade"
            GRADUAL -> "Gradual"
        }
}

/**
 * Walks a list of steps and writes a color frame for each, holding it for that
 * step's dwell. The strip has no firmware sequence mode, so the alternation is
 * driven from the phone.
 *
 * Frames go out through [send] so this class stays free of BLE and Android
 * graphics, which keeps it unit testable.
 */
class SequencePlayer(private val send: (ByteArray) -> Unit) {

    private companion object {
        const val TAG = "sequence"
        const val LINK_POLL_MS = 250L

        // The strip's own effects run at its internal rate. These come over BLE,
        // so a smaller step means smoother motion but less headroom per frame.
        // 35ms is about the acknowledged write time on this strip.
        const val FADE_STEP_MS = 35L
        const val MAX_FADE_STEPS = 90
    }

    /**
     * Returns whether the link can take a frame. The loop holds its step while
     * this is false, so a dropped link does not drift the index. Defaults to
     * always connected so the player works without BLE and in tests.
     */
    var isConnected: () -> Boolean = { true }

    var playing by mutableStateOf(false)
        private set

    var currentIndex by mutableStateOf(-1)
        private set

    private var job: Job? = null

    fun toggle(
        scope: CoroutineScope,
        steps: List<SequenceStep>,
        startIndex: Int = 0,
        fadeMs: Long = 0,
        transition: Transition = Transition.CROSSFADE,
    ) {
        AppLog.d(TAG, "toggle(steps=${steps.size}, playing=$playing)")
        if (playing) stop() else start(scope, steps, startIndex, fadeMs, transition)
    }

    fun start(
        scope: CoroutineScope,
        steps: List<SequenceStep>,
        startIndex: Int = 0,
        fadeMs: Long = 0,
        transition: Transition = Transition.CROSSFADE,
    ) {
        if (steps.isEmpty()) {
            AppLog.e(TAG, "start called with no steps")
            return
        }
        AppLog.d(
            TAG,
            "start with ${steps.size} steps, from $startIndex, " +
                "${transition.label} ${fadeMs}ms",
        )
        stop()
        playing = true
        job = scope.launch {
            var index = ((startIndex % steps.size) + steps.size) % steps.size
            var previous = steps[index].color
            while (isActive) {
                // Freeze on the current step while the link is down instead of
                // writing into a dead connection and drifting the index.
                if (!isConnected()) {
                    AppLog.v(TAG, "link down, holding step $index")
                    delay(LINK_POLL_MS)
                    continue
                }
                currentIndex = index
                val step = steps[index]
                AppLog.v(TAG, "tick $index ${hex(step.color)} for ${step.dwellMs}ms")
                val faded = sendColor(step.color, previous, fadeMs, transition)
                // The transition counts toward the hold, so enabling it does not
                // make the whole sequence slower.
                delay((step.dwellMs - faded).coerceAtLeast(0L))
                previous = step.color
                index = (index + 1) % steps.size
            }
        }
        AppLog.d(TAG, "player job started")
    }

    /**
     * Send the step color, stepping through intermediate colors when a
     * transition is selected. The strip itself has no transition command for
     * arbitrary colors, so the frames come from here, which means a transition
     * only runs while connected. Returns how long it took.
     */
    private suspend fun sendColor(
        target: Int,
        previous: Int,
        fadeMs: Long,
        transition: Transition,
    ): Long {
        if (transition == Transition.CUT || fadeMs <= 0L || previous == target) {
            send(ColorCal.frame((target shr 16) and 0xFF, (target shr 8) and 0xFF, target and 0xFF))
            return 0L
        }
        val spans = ((fadeMs / FADE_STEP_MS).toInt()).coerceIn(1, MAX_FADE_STEPS)
        val stepMs = fadeMs / spans
        for (i in 1..spans) {
            val f = i.toFloat() / spans
            val color = when {
                i == spans -> target
                transition == Transition.GRADUAL -> ColorBlend.gradual(previous, target, f)
                else -> ColorBlend.crossfade(previous, target, f)
            }
            send(
                ColorCal.frame(
                    (color shr 16) and 0xFF,
                    (color shr 8) and 0xFF,
                    color and 0xFF,
                )
            )
            delay(stepMs)
        }
        return stepMs * spans
    }

    fun stop() {
        if (!playing && job == null) return
        AppLog.d(TAG, "stop(playing=$playing)")
        job?.cancel()
        job = null
        playing = false
        currentIndex = -1
    }

    private fun hex(argb: Int): String = "#%06X".format(argb and 0xFFFFFF)
}

/**
 * Interpolation for the phone driven transitions. Pure Kotlin so it runs in the
 * JVM tests.
 *
 * Crossfade blends in linear light, which avoids the muddy midpoint that raw
 * sRGB blending gives. Gradual moves through hue instead, the way the strip's
 * own gradual effects do.
 */
internal object ColorBlend {

    fun crossfade(from: Int, to: Int, fraction: Float): Int {
        val f = fraction.coerceIn(0f, 1f)
        fun linear(value: Int) = (value / 255f).pow(2.2f)
        fun mix(a: Int, b: Int): Int {
            val l = (linear(a) + (linear(b) - linear(a)) * f).coerceIn(0f, 1f)
            return (l.pow(1f / 2.2f) * 255f).roundToInt()
        }
        return (mix(red(from), red(to)) shl 16) or
            (mix(green(from), green(to)) shl 8) or
            mix(blue(from), blue(to))
    }

    fun gradual(from: Int, to: Int, fraction: Float): Int {
        val f = fraction.coerceIn(0f, 1f)
        val a = toHsv(from)
        val b = toHsv(to)
        // Hue is meaningless for gray, so fall back to a light blend.
        if (a[1] < 0.08f || b[1] < 0.08f) return crossfade(from, to, f)
        var dh = b[0] - a[0]
        if (dh > 180f) dh -= 360f
        if (dh < -180f) dh += 360f
        val hue = (a[0] + dh * f + 360f) % 360f
        val saturation = a[1] + (b[1] - a[1]) * f
        val value = a[2] + (b[2] - a[2]) * f
        return fromHsv(hue, saturation, value)
    }

    private fun red(color: Int) = (color shr 16) and 0xFF
    private fun green(color: Int) = (color shr 8) and 0xFF
    private fun blue(color: Int) = color and 0xFF

    private fun toHsv(color: Int): FloatArray {
        val r = red(color) / 255f
        val g = green(color) / 255f
        val b = blue(color) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val delta = max - min
        val hue = when {
            delta < 1e-6f -> 0f
            max == r -> 60f * (((g - b) / delta) % 6f)
            max == g -> 60f * ((b - r) / delta + 2f)
            else -> 60f * ((r - g) / delta + 4f)
        }
        val saturation = if (max <= 0f) 0f else delta / max
        return floatArrayOf(if (hue < 0f) hue + 360f else hue, saturation, max)
    }

    private fun fromHsv(hue: Float, saturation: Float, value: Float): Int {
        val h = ((hue % 360f) + 360f) % 360f
        val c = value * saturation
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = value - c
        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        fun channel(v: Float) = ((v + m).coerceIn(0f, 1f) * 255f).roundToInt()
        return (channel(r1) shl 16) or (channel(g1) shl 8) or channel(b1)
    }
}
