package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.Splits
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A floor that runs on smoothly up a wide concave round into a back wall, and a pocket's wall standing on the round at a
 * slant, coming down the round towards where it leaves the floor, to an upright corner with a square side wall. The
 * fillet round the slanted wall's foot touches the round where the foot stands high on it; further along the strip of
 * round in front of the wall grows narrower than the ball, and the ball rolls off the round onto the floor, part-way
 * along the edge, passing over the strip (the reference door-stop STEP fixture: the radius 4 fillet at the foot of wall 10 over the
 * radius 24 round 55, rolling onto floor 58, laid back when the radius 8 fillet under it is deleted).
 */
class FilletOffARoundTest {
    @Test
    fun aFilletWhoseBallRollsOffARoundOntoTheFloorPassesOverTheStripBetween() {
        val body = pocket()
        val foot = body.edges.single { edge -> faces(body, edge).let { it.any(::slanted) && it.any { face -> face.surface is Cylinder } } }
        val corner = body.edges.single { edge -> edge.curve is Line && faces(body, edge).let { it.any(::slanted) && it.any(::side) } }
        val made = Blends.fillet(body, listOf(foot, corner), RADIUS, "f").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made).map { it.message }, "the check")
        assertNear(rolledOver(), slab(made) - slab(body), 1e-7, "what the fillet adds where its ball touches the floor:")
    }

    private fun faces(body: Body, edge: Edge) = body.faces.filter { edge in it.edges }

    private fun slanted(face: Face) =
        face.surface is Plane && abs(face.normalAt(face.edges.first().midpoint).let { it.x * 4 - it.y }) < 1e-9 &&
            face.normalAt(face.edges.first().midpoint).y < -0.5

    private fun side(face: Face) = face.surface is Plane && abs(face.normalAt(face.edges.first().midpoint).x + 1) < 1e-9 &&
        abs(face.bounds.minX - CORNER_X) < 1e-9

    /** The volume of [body] between two upright planes across the wall, where the ball has rolled onto the floor. */
    private fun slab(body: Body): Double {
        val past = Splits.byPlane(body, Vec3(FROM, 0.0, 0.0), Vec3.X, "a").orThrow().front.single()
        return Splits.byPlane(past, Vec3(TO, 0.0, 0.0), Vec3.X, "b").orThrow().rear.single().properties.volume
    }

    /**
     * Between the planes, what the fillet adds: on each upright plane across the wall the corner its quarter circle
     * fills against the wall and the floor's plane, as wide as the plane meets the fillet's cylinder at a slant, less
     * the strip of round in front of the wall, which stands in that corner, summed by Simpson's rule.
     */
    private fun rolledOver(): Double {
        val along = 1 / sqrt(1 + SLOPE * SLOPE)
        val fill = RADIUS * RADIUS * (1 - PI / 4) / along
        val steps = 400
        val h = (TO - FROM) / steps
        val at = { i: Int -> fill - underStrip(footAt(FROM + h * i)) }
        return h / 3 * (at(0) + at(steps) + (1 until steps).sumOf { i -> at(i) * if (i % 2 == 1) 4 else 2 })
    }

    /** Where the slanted wall stands across the round, at [x]. */
    private fun footAt(x: Double) = CORNER_Y + (CORNER_X - x) * SLOPE

    /** The area between the round and the floor's plane, from where they touch to [y]. */
    private fun underStrip(y: Double) = ROUND * y - (y * sqrt(ROUND * ROUND - y * y) / 2 + ROUND * ROUND * asin(y / ROUND) / 2)

    private fun pocket(): Body {
        val start = Vec2(-20.0, -10.0)
        val path = ProfileLoop.Path(
            start,
            listOf(
                Segment.LineTo(Vec2(34.0, -10.0)),
                Segment.LineTo(Vec2(34.0, 40.0)),
                Segment.LineTo(Vec2(ROUND, 40.0)),
                Segment.LineTo(Vec2(ROUND, ROUND)),
                Segment.ArcTo(Vec2(0.0, 0.0), Vec2(0.0, ROUND), false),
                Segment.LineTo(Vec2(-20.0, 0.0)),
                Segment.LineTo(start),
            ),
        )
        val cove = Solids.extrude(Profile(path), Frame(Vec3(-30.0, 0.0, 0.0), Vec3.Y, Vec3.Z), 60.0, "c").orThrow()
        val side = Solids.box(Vec3(20.0, 50.0, 35.0), "s", Frame(Vec3(CORNER_X, -20.0, -5.0), Vec3.X, Vec3.Y)).orThrow()
        val far = footAt(-30.0)
        val behind = Profile(
            ProfileLoop.Path(
                Vec2(CORNER_X, CORNER_Y),
                listOf(Vec2(CORNER_X, 30.0), Vec2(-30.0, 30.0), Vec2(-30.0, far), Vec2(CORNER_X, CORNER_Y)).map(Segment::LineTo),
            ),
        )
        val wall = Solids.extrude(behind, Frame(Vec3(0.0, 0.0, -5.0), Vec3.X, Vec3.Y), 35.0, "w").orThrow()
        return Booleans.union(Booleans.union(cove, side).orThrow(), wall).orThrow()
    }

    private companion object {
        const val ROUND = 24.0
        const val RADIUS = 4.0
        const val CORNER_X = 10.0
        const val CORNER_Y = 1.0
        const val SLOPE = 0.25
        const val FROM = 1.5
        const val TO = 5.0
    }
}
