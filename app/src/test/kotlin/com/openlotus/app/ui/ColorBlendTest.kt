package com.openlotus.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorBlendTest {

    private fun red(color: Int) = (color shr 16) and 0xFF
    private fun green(color: Int) = (color shr 8) and 0xFF
    private fun blue(color: Int) = color and 0xFF

    @Test
    fun crossfadeHitsBothEnds() {
        assertEquals(0xFF0000, ColorBlend.crossfade(0xFF0000, 0x00FF00, 0f))
        assertEquals(0x00FF00, ColorBlend.crossfade(0xFF0000, 0x00FF00, 1f))
    }

    @Test
    fun crossfadeKeepsTheMidpointBright() {
        val mid = ColorBlend.crossfade(0xFF0000, 0x00FF00, 0.5f)
        // Linear light lands near 186 per channel, well above a raw 128 blend.
        assertTrue("red was ${red(mid)}", red(mid) > 170)
        assertTrue("green was ${green(mid)}", green(mid) > 170)
        assertEquals(0, blue(mid))
    }

    @Test
    fun gradualMovesThroughHue() {
        val mid = ColorBlend.gradual(0xFF0000, 0x0000FF, 0.5f)
        // The short arc from red to blue passes through magenta, not gray.
        assertTrue("red was ${red(mid)}", red(mid) > 200)
        assertTrue("blue was ${blue(mid)}", blue(mid) > 100)
        assertTrue("green was ${green(mid)}", green(mid) < 30)
    }

    @Test
    fun gradualFallsBackForGray() {
        val mid = ColorBlend.gradual(0x808080, 0xFFFFFF, 0.5f)
        assertEquals(red(mid), green(mid))
        assertEquals(green(mid), blue(mid))
        assertTrue("gray was ${red(mid)}", red(mid) in 180..220)
    }

    @Test
    fun labelsAreReadable() {
        assertEquals("Cut", Transition.CUT.label)
        assertEquals("Crossfade", Transition.CROSSFADE.label)
        assertEquals("Gradual", Transition.GRADUAL.label)
    }
}
