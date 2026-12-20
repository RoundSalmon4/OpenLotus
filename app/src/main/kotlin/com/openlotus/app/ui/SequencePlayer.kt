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
import kotlin.math.roundToInt

/** One step of a sequence: a color and how long to hold it. */
data class SequenceStep(val color: Int, val dwellMs: Long)

/**
 * Walks a list of steps and writes a static color frame for each, holding it for
 * that step's dwell. The strip has no firmware sequence mode, so the alternation
 * is driven from the phone.
 *
 * Frames go out through [send] so this class stays free of BLE and Android
 * graphics, which keeps it unit testable.
 */
class SequencePlayer(private val send: (ByteArray) -> Unit) {

    private companion object {
        const val TAG = "sequence"
        const val LINK_POLL_MS = 250L
        const val FADE_STEP_MS = 45L
        const val MAX_FADE_STEPS = 30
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

    fun toggle(scope: CoroutineScope, steps: List<SequenceStep>, startIndex: Int = 0, fadeMs: Long = 0) {
        AppLog.d(TAG, "toggle(steps=${steps.size}, playing=$playing)")
        if (playing) stop() else start(scope, steps, startIndex, fadeMs)
    }

    fun start(scope: CoroutineScope, steps: List<SequenceStep>, startIndex: Int = 0, fadeMs: Long = 0) {
        if (steps.isEmpty()) {
            AppLog.e(TAG, "start called with no steps")
            return
        }
        AppLog.d(TAG, "start with ${steps.size} steps, from $startIndex, fade ${fadeMs}ms")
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
                val faded = sendColor(step.color, previous, fadeMs)
                // The fade counts toward the hold, so turning it on does not make
                // the whole sequence slower.
                delay((step.dwellMs - faded).coerceAtLeast(0L))
                previous = step.color
                index = (index + 1) % steps.size
            }
        }
        AppLog.d(TAG, "player job started")
    }

    /**
     * Send the step color, optionally stepping through intermediate colors so the
     * change is a fade instead of a jump. The strip itself has no transition, so
     * the frames come from here, which means a fade only runs while connected.
     * Returns how long the fade took.
     */
    private suspend fun sendColor(target: Int, previous: Int, fadeMs: Long): Long {
        if (fadeMs <= 0L || previous == target) {
            send(ColorCal.frame((target shr 16) and 0xFF, (target shr 8) and 0xFF, target and 0xFF))
            return 0L
        }
        val spans = ((fadeMs / FADE_STEP_MS).toInt()).coerceIn(1, MAX_FADE_STEPS)
        val stepMs = fadeMs / spans
        for (i in 1..spans) {
            val f = i.toFloat() / spans
            send(
                ColorCal.frame(
                    blend(previous, target, 16, f),
                    blend(previous, target, 8, f),
                    blend(previous, target, 0, f),
                )
            )
            delay(stepMs)
        }
        return stepMs * spans
    }

    private fun blend(from: Int, to: Int, shift: Int, fraction: Float): Int {
        val a = (from shr shift) and 0xFF
        val b = (to shr shift) and 0xFF
        return (a + (b - a) * fraction).roundToInt().coerceIn(0, 255)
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
