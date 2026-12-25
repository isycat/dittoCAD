package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceOffsets
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The outer side of a letter's bend, a free-form strip, offset further than the letter's stroke is wide. */
class StrokePassedTest {
    private val tolerance = Tolerance.DEFAULT

    /** An L of a stroke 0.5 wide, 0.4 high, its bend between the parabola from (0, 1) to (1, 0) and one half its size. */
    private fun letter(above: Double): Body {
        fun bend(size: Double, shift: Double, back: Boolean): Segment {
            val from = Vec3(shift, shift + size, 0.0)
            val to = Vec3(shift + size, shift, 0.0)
            val points = listOf(from, Vec3(shift, shift, 0.0), to).let { if (back) it.reversed() else it }
            val curve = BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), points)
            return Segment.CurveTo(Vec2(points.last().x, points.last().y), curve)
        }
        val sides = listOf(
            Segment.LineTo(Vec2(0.0, 1.0)),
            bend(1.0, 0.0, back = false),
            Segment.LineTo(Vec2(3.0, 0.0)),
            Segment.LineTo(Vec2(3.0, 0.5)),
            Segment.LineTo(Vec2(1.0, 0.5)),
            bend(0.5, 0.5, back = true),
            Segment.LineTo(Vec2(0.5, 3.0)),
            Segment.LineTo(Vec2(0.0, 3.0)),
        )
        val frame = Frame.WORLD.copy(origin = Vec3(0.0, 0.0, above))
        return Solids.extrude(Profile(ProfileLoop.Path(Vec2(0.0, 3.0), sides)), frame, 0.4, "letter", tolerance).orFail()
    }

    private fun plate(): Body = Solids.extrude(Profile.rectangle(8.0, 8.0, Vec2(-2.0, -2.0)), Frame.WORLD, 2.0, "plate", tolerance).orFail()

    private fun Body.outer(): Face = faces.filter { it.surface is BSplineSurface }.maxBy { abs(it.measure.area) }

    /** The bend's outer side offset by [distance], alone and as the app drags it: how much [body] grows, every face checked. */
    private fun grownBy(body: Body, distance: Double): Double {
        val outer = body.outer()
        val made = FaceOffsets.offset(body, outer.name, distance, tolerance).orFail()
        val dragged = Shells.moveFace(body, outer.name, distance, tolerance).orFail()
        for (one in listOf(made, dragged)) {
            assertTrue(BodyCheck.findings(one, tolerance).isEmpty())
            assertEquals(0, one.faces.count { it.surface is BSplineSurface }, "both sides of the bend are gone")
        }
        assertEquals(made.properties.volume, dragged.properties.volume, 1e-9)
        return made.properties.volume - body.properties.volume
    }

    // Between the two parabolas and the walls x = 1 and y = 1 lie 5/6 of a 1 mm square less 5/6 of a 0.5 mm one: 0.625 mm².
    private val bend = 0.625 * 0.4

    @Test
    fun aRaisedStrokePassedLosesAllBetweenTheWallsAtItsEnds() {
        val raised = Booleans.union(plate(), letter(above = 2.0), tolerance).orFail()
        assertEquals(-bend, grownBy(raised, -0.8), 1e-6)
    }

    @Test
    fun aSunkStrokePassedIsFilledBetweenTheWallsAtItsEnds() {
        val sunk = Booleans.subtract(plate(), letter(above = 1.6), tolerance).orFail()
        assertEquals(bend, grownBy(sunk, 0.8), 1e-6)
    }

    @Test
    fun wallsThatCrossBeforeTheStripLandsEndWhereTheyCross() {
        val raised = Booleans.union(plate(), letter(above = 2.0), tolerance).orFail()
        assertEquals(-bend, grownBy(raised, -1.2), 1e-6)
    }

    @Test
    fun aSideThatFoldsWhereItLandsIsRefused() {
        val ground = Frame.WORLD.copy(origin = Vec3(0.0, 0.0, 2.0))
        val post = Solids.extrude(Profile.rectangle(0.2, 0.2, Vec2(0.75, 0.75)), ground, 0.4, "post", tolerance)
        val raised = Booleans.union(plate(), letter(above = 2.0), tolerance).orFail()
        val body = Booleans.union(raised, post.orFail(), tolerance).orFail()
        val refused = Shells.moveFace(body, body.outer().name, -0.8, tolerance)
        assertTrue("folds it over itself" in assertIs<Outcome.Failed>(refused).failure.message)
    }
}
