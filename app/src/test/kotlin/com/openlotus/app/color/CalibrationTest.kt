package com.openlotus.app.color

import com.openlotus.protocol.Commands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrationTest {

    @Test
    fun identitySendsAndShowsTheSameColor() {
        ColorCal.current = Calibration()
        assertEquals(Triple(255, 190, 120), ColorCal.drive(255, 190, 120))
        assertEquals(Triple(255, 190, 120), ColorCal.achieved(255, 190, 120))
        assertTrue(ColorCal.current.isIdentity)
    }

    @Test
    fun aStrongChannelIsDrivenLowerAndStillReachesTheTarget() {
        // Green runs strong on this strip, so it needs less drive to hit 255.
        val cal = Calibration(greenGain = 1.25f)
        val drive = cal.drive(255, cal.greenGain)
        assertTrue("expected less than full drive, got $drive", drive < 255)
        assertEquals(255, cal.achieved(255, cal.greenGain))
        assertFalse(cal.isClipped(255, cal.greenGain))
    }

    @Test
    fun warmWhiteSurvivesCalibration() {
        // This is the case that did not work when the gain was applied in the
        // same direction as the strip. The picked color has to come back out.
        val cal = Calibration(redGain = 1.0f, greenGain = 1.25f, blueGain = 1.1f)
        val achieved = Triple(
            cal.achieved(255, cal.redGain),
            cal.achieved(190, cal.greenGain),
            cal.achieved(120, cal.blueGain),
        )
        assertTrue("red was ${achieved.first}", achieved.first in 254..255)
        assertTrue("green was ${achieved.second}", achieved.second in 189..190)
        assertTrue("blue was ${achieved.third}", achieved.third in 119..120)
    }

    @Test
    fun aWeakChannelReportsItsCeiling() {
        val cal = Calibration(blueGain = 0.8f)
        assertEquals(204, cal.ceiling(0.8f))
        assertEquals(204, cal.achieved(255, 0.8f))
        assertTrue(cal.isClipped(255, 0.8f))
        assertFalse(cal.isClipped(120, 0.8f))
    }

    @Test
    fun gammaShapesTheDimEndWithoutChangingTheResult() {
        val cal = Calibration(gamma = 2f)
        val drive = cal.drive(128, 1f)
        assertTrue("expected a dimmer drive than 128, got $drive", drive < 128)
        assertTrue(cal.achieved(128, 1f) in 127..128)
    }

    @Test
    fun clippedChannelsNamesTheOnesThatCannotReach() {
        ColorCal.current = Calibration(redGain = 0.6f, greenGain = 1f, blueGain = 0.7f)
        try {
            assertEquals(listOf("red", "blue"), ColorCal.clippedChannels(255, 128, 255))
            assertEquals(emptyList<String>(), ColorCal.clippedChannels(100, 100, 100))
        } finally {
            ColorCal.current = Calibration()
        }
    }

    @Test
    fun packedColorIsOpaqueSoComposeCanDrawIt() {
        ColorCal.current = Calibration(greenGain = 1.25f)
        try {
            val packed = ColorCal.packed(255, 190, 120)
            assertEquals(0xFF, (packed ushr 24) and 0xFF)
            assertEquals(255, (packed shr 16) and 0xFF)
            assertEquals(190, (packed shr 8) and 0xFF)
            assertEquals(120, packed and 0xFF)
        } finally {
            ColorCal.current = Calibration()
        }
    }

    @Test
    fun frameUsesTheDriveValue() {
        ColorCal.current = Calibration(greenGain = 1.25f)
        try {
            val expected = Commands.color(255, 204, 255)
            val actual = ColorCal.frame(255, 255, 255)
            assertEquals(expected.toList(), actual.toList())
        } finally {
            ColorCal.current = Calibration()
        }
    }
}
