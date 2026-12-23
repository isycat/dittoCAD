package dittocad.kernel

import dittocad.kernel.construct.CurvedOffsetSlab
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A curved face pushed in between walls that lean away from it runs on to them, as a flat one does: its slab's sides
 * stood upright, and left a step along each wall. Past where the file ended its surface, the surface carries on.
 */
class CurvedFacePushedInTest {
    /** A bar whose section narrows upwards to a curved top. */
    private fun bar(): Body {
        val foot = Vec2(0.0, 0.0)
        val (right, left) = Vec2(8.0, 4.0) to Vec2(2.0, 4.0)
        val top = BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), listOf(right, Vec2(5.0, 5.0), left).map { Vec3(it.x, it.y, 0.0) })
        val sides = listOf(Segment.LineTo(Vec2(10.0, 0.0)), Segment.LineTo(right), Segment.CurveTo(left, top), Segment.LineTo(foot))
        return Solids.extrude(Profile(ProfileLoop.Path(foot, sides)), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), LENGTH, "bar").orThrow()
    }

    @Test
    fun itRunsOnToTheWallsThatLeanAwayFromIt() {
        val bar = bar()
        val top = bar.faces.single { it.surface is BSplineSurface }
        val made = assertNotNull(CurvedOffsetSlab.moved(bar, top.name, -DEPTH, Tolerance.DEFAULT))
        assertEquals(bar.faces.size, made.faces.size, "no step is left")
        val (before, after) = checkedProperties(bar).volume to checkedProperties(made).volume
        val upright = abs(top.measure.area) * DEPTH
        assertTrue(before - after > upright, "it takes off more than upright sides would: ${before - after}")
        val open = made.faces.fold(Vec3.ZERO) { sum, face -> sum + face.measure.facing }
        assertNear(Vec3.ZERO, open, CLOSED, "its faces close")
    }

    private companion object {
        const val LENGTH = 6.0
        const val DEPTH = 0.5
        const val CLOSED = 1e-5
    }
}
