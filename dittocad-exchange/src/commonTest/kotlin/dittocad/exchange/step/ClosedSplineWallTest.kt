package dittocad.exchange.step

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.BSplineSurface
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The profile's area, integrated along the spline itself, times the height. */
private const val VOLUME = 908.759467301
private const val CLOSE = 1e-6

/**
 * A wall that is one face round a closed spline, carried along a line, as a file may write a block or a pocket
 * drawn with one closed spline. The file writes the spline periodic, its knots running past its domain, so the wall
 * read from it did not close on itself: its two rims were then an outline and a hole in it, and the file did not open
 * ("a hole of a split face lies in no region").
 */
class ClosedSplineWallTest {
    @Test
    fun theBlockOpensWithItsWallOneFaceRound() {
        val solid = StepImport.read(CLOSED_SPLINE_WALL_BLOCK).single()
        assertTrue(solid.findings.isEmpty(), "read with findings: ${solid.findings}")
        assertEquals(3, solid.body.faces.size, "the wall and its two ends")
        val wall = solid.body.faces.single { it.surface is BSplineSurface }
        assertNotNull(wall.surface.periodU, "the wall closes round its spline")
        val volume = MassProperties.of(solid.body).volume
        assertTrue(abs(volume - VOLUME) <= VOLUME * CLOSE, "the block holds $volume mm³, written $VOLUME")
    }
}
