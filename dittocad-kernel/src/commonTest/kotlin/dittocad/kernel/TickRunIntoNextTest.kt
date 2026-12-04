package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.FaceMoves
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A scale's tick marks up a ring's round wall, as the Wabeco "Anneau gradué" (KB-35): V grooves a millimetre apart,
 * rounded at the root, run out through the chamfer round the ring's foot. A flank pushed into the land past the next
 * mark's flank opens the two marks into one groove: the flank meets the next mark's root round where it now runs into
 * it, the root round goes back between the flanks where they now meet, and the ring's foot, which the flank's sharp
 * corner would pass through on the way, is as it was.
 */
class TickRunIntoNextTest {
    private fun disc(): Body = Solids.revolve(
        Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(RADIUS - FOOT, 0.0), Vec2(RADIUS, FOOT), Vec2(RADIUS, HIGH), Vec2(0.0, HIGH))),
        Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        TWO_PI,
        "ring",
    ).orThrow()

    /**
     * A right-angled V across the wall, its root at [apex] rounded to [ROOT] where [rounded], seen across the mark: x
     * round the wall, y out from the ring's axis.
     */
    private fun vee(apex: Vec2, rounded: Boolean): Profile {
        val topRight = Vec2(apex.x + (RADIUS + OUT - apex.y), RADIUS + OUT)
        val topLeft = Vec2(apex.x - (RADIUS + OUT - apex.y), RADIUS + OUT)
        if (!rounded) return Profile.polygon(listOf(apex, topRight, topLeft))
        val touch = ROOT / sqrt(2.0)
        val centre = Vec2(apex.x, apex.y + ROOT * sqrt(2.0))
        val left = Vec2(apex.x - touch, apex.y + touch)
        val right = Vec2(apex.x + touch, apex.y + touch)
        return Profile(
            ProfileLoop.Path(
                left,
                listOf(Segment.ArcTo(right, centre, true), Segment.LineTo(topRight), Segment.LineTo(topLeft), Segment.LineTo(left)),
            ),
        )
    }

    /** The ring with a mark at each of [marks], counted in steps round from +y, the one at 0 rooted at [first]. */
    private fun ring(marks: List<Int>, rounded: Boolean, first: Vec2 = Vec2(0.0, RADIUS - HALF)): Body = marks.fold(disc()) { body, at ->
        val turn = at * STEP / RADIUS
        val frame = Frame(Vec3(0.0, 0.0, -1.0), Vec3(cos(turn), sin(turn), 0.0), Vec3(-sin(turn), cos(turn), 0.0))
        val apex = if (at == 0) first else Vec2(0.0, RADIUS - HALF)
        Booleans.subtract(body, Solids.extrude(vee(apex, rounded), frame, CEILING + 1.0, "tick$at").orThrow()).orThrow()
    }

    /** The middle mark's flank towards +x, facing back into its groove. */
    private fun flank(body: Body): Face = body.faces.single { face ->
        face.surface is Plane && face.bounds.center.x in 0.0..HALF && face.bounds.center.y in RADIUS - HALF..RADIUS + HALF &&
            face.normalAt(face.edges.first().midpoint).let { it.x < -0.5 && it.y > 0.5 }
    }

    private fun foot(body: Body): Face = body.faces.single { face ->
        face.surface is Plane && abs(face.bounds.min.z) < Tolerance.DEFAULT.linear && abs(face.bounds.max.z) < Tolerance.DEFAULT.linear
    }

    private fun assertRunsIntoTheNext(rounded: Boolean) {
        val body = ring(MARKS, rounded)
        val face = flank(body)
        val normal = face.normalAt(face.edges.first().midpoint)
        // Pushed in square to itself, the flank's line moves its root along the flank across by the push over root two.
        val pushed = ring(MARKS, rounded, Vec2(BY / sqrt(2.0), RADIUS - HALF - BY / sqrt(2.0)))
        listOf(
            "shifted" to Shells.shiftFace(body, face.name, normal * -BY, Tolerance.DEFAULT).orThrow(),
            "moved" to FaceMoves.moved(body, face.name, -BY, Tolerance.DEFAULT) { true },
        ).forEach { (how, made) ->
            assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).map { it.message }, "$how sound")
            assertNear(pushed.properties.volume, made.properties.volume, VOLUME, "$how:")
            assertEquals(pushed.faces.size, made.faces.size, "$how: ${made.faces.map { it.name.value }}")
            val moved = made.faceNamed(face.name)
            assertTrue(moved?.surface is Plane, "$how: the flank keeps its name")
            assertNear(foot(body).bounds.max, foot(made).bounds.max, Tolerance.DEFAULT.linear, "$how: the foot as it was")
        }
    }

    @Test
    fun aSharpFlankPushedPastTheNextMarksFlankRunsIntoIt() = assertRunsIntoTheNext(false)

    @Test
    fun aRootedFlankPushedPastTheNextMarksFlankRunsIntoItsRootRound() = assertRunsIntoTheNext(true)

    private companion object {
        const val RADIUS = 15.0
        const val FOOT = 0.5
        const val HIGH = 10.0
        const val CEILING = 2.6
        const val OUT = 1.0

        /** Half a mark's width at the wall, how far apart the marks stand round it, and its root round's radius. */
        const val HALF = 0.25
        const val STEP = 1.0
        const val ROOT = 0.3

        /** Further than the land to the next mark, half a step, over root two. */
        const val BY = 0.5
        const val VOLUME = 1e-9
        val MARKS = listOf(-2, -1, 0, 1, 2)
    }
}
