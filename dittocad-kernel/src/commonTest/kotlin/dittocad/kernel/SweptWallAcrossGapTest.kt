package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.MeasureWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A raised U on a plate, its walls written as B-splines swept straight up as a file writes a mark's (an RC buggy
 * bearing's raised mark, KB-29). The left arm's inner wall near its top, pushed out across the gap, runs into the right
 * arm, which stands taller: the wall moved alone would run through the right arm's wall, and was refused. The wall
 * below it, running on smoothly into it, is carried along and fades back into itself short of the gap.
 */
class SweptWallAcrossGapTest {
    /** A straight B-spline piece from [from] to [to], of degree two, as a file writes a mark's wall. */
    private fun straight(from: Vec2, to: Vec2) = curve(from, Vec2((from.x + to.x) / 2, (from.y + to.y) / 2), to)

    /** A quadratic B-spline piece through [points]. */
    private fun curve(vararg points: Vec2) = BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), points.map { Vec3(it.x, it.y, 0.0) })

    /** The pieces of a path through [corners], each straight. */
    private fun through(vararg corners: Vec2): List<Segment> = corners.toList().zipWithNext { a, b -> Segment.CurveTo(b, straight(a, b)) }

    /** The left arm's inner wall from (4, 3) up to (4, 8): straight, then in two curves running on smoothly. */
    private val inner = listOf(
        Segment.CurveTo(Vec2(3.8, 6.0), straight(Vec2(4.0, 3.0), Vec2(3.8, 6.0))),
        Segment.CurveTo(Vec2(3.95, 7.0), curve(Vec2(3.8, 6.0), Vec2(3.97, 6.5), Vec2(3.95, 7.0))),
        Segment.CurveTo(Vec2(4.0, 8.0), curve(Vec2(3.95, 7.0), Vec2(3.93, 7.5), Vec2(4.0, 8.0))),
    )

    /** The plate with a mark [HIGH] high raised on it, its outline from (2, 2) along [outline]. */
    private fun marked(outline: List<Segment>): Body {
        val plate = box(10.0, 10.0, 1.0, name = "plate")
        val profile = Profile(ProfileLoop.Path(Vec2(2.0, 2.0), outline))
        val mark = Solids.extrude(profile, Frame.WORLD.copy(origin = Vec3(0.0, 0.0, 1.0)), HIGH, "mark").orThrow()
        return Booleans.union(plate, mark).orThrow()
    }

    /** The U's outline from (2, 2) anticlockwise: the right arm 4.2 to 6 across, up to y = 8.5, the left up to y = 8. */
    private val u = through(Vec2(2.0, 2.0), Vec2(6.0, 2.0), Vec2(6.0, 8.5), Vec2(4.2, 8.5), Vec2(4.2, 3.0), Vec2(4.0, 3.0)) + inner +
        through(Vec2(4.0, 8.0), Vec2(2.0, 8.0), Vec2(2.0, 2.0))

    /** The U with no right arm: an L. */
    private val l =
        through(Vec2(2.0, 2.0), Vec2(6.0, 2.0), Vec2(6.0, 3.0), Vec2(4.0, 3.0)) + inner +
            through(Vec2(4.0, 8.0), Vec2(2.0, 8.0), Vec2(2.0, 2.0))

    /** The face of [body] along the left arm's inner wall near y = [y]. */
    private fun wallAt(body: Body, y: Double): Face = body.faces.filter { face ->
        face.surface is BSplineSurface && face.edges.all { it.midpoint.x in 3.6..4.15 }
    }.minBy { abs(it.bounds.center.y - y) }

    @Test
    fun aSweptWallBeforeTheGapClosesMeasuresTheSameInItsMirror() {
        val counts = listOf(10, 1000).map { count ->
            forgetLately()
            val part = marked(u)
            val moved = Shells.moveFace(part, wallAt(part, 7.5).name, 0.1).orThrow()
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (30.0 + 2.0 * it), "far$it").faces }
            val stock = Body(part.faces + boxes)
            val made = Body(moved.faces + boxes)
            val before = MeasureWork.pieces
            val added = MassProperties.taken(made, stock, part.bounds)
            val pieces = MeasureWork.pieces - before
            assertTrue(pieces > 0)
            assertNear(checkedProperties(moved).volume - part.properties.volume, added)
            pieces
        }
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aCurvedWallPushedAcrossTheGapJoinsTheArmsAsTheArmMovedAloneJoinedWithThem() {
        val body = marked(u)
        val alone = marked(l)
        // Across the gap, to the right arm and on into it.
        listOf(0.2, 0.3, 0.6, 1.0).forEach { by ->
            val armMoved = Shells.moveFace(alone, wallAt(alone, 7.5).name, by).orThrow()
            val expected = Booleans.union(body, armMoved).orThrow()
            val moved = Shells.moveFace(body, wallAt(body, 7.5).name, by).orThrow()
            // The arm moved alone, joined with the U, meets the U's wall it fades back into along a stretch, and its
            // mirror image is built only so near: it is what the move is held to, not what is checked.
            assertNear(MassProperties.of(expected).volume, checkedProperties(moved).volume, 1e-7, "pushed $by:")
        }
    }

    private companion object {
        const val HIGH = 0.5
    }
}
