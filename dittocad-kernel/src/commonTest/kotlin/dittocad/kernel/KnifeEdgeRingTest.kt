package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A ring of horn-shaped section turned about an axis 20 mm away: a quarter disc of radius 10 less the half disc of
 * radius 5 on its edge, so its tip and root are knife edges round the ring, closed circles each with one corner, as a
 * bottle's neck bead has (decision 12). A round moved into the ring meets the other anew short of the old tip, and the
 * corner is found there on the curve the moved surfaces meet in; moved out, the two part, and the move is refused at
 * the knife edge. Against Pappus: 2π times the section's moment about the axis, integrated across the section.
 */
class KnifeEdgeRingTest {
    private val ring = Solids.revolve(
        Profile(
            ProfileLoop.Path(
                Vec2(WALL + 10.0, 0.0),
                listOf(
                    Segment.ArcTo(Vec2(WALL, 10.0), Vec2(WALL, 0.0), true),
                    Segment.LineTo(Vec2(WALL, 0.0)),
                    Segment.ArcTo(Vec2(WALL + 10.0, 0.0), Vec2(WALL + 5.0, 0.0), false),
                ),
            ),
        ),
        Frame.WORLD,
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        2 * PI,
        "r",
    ).orThrow()

    /**
     * The ring's volume, its section inside the circle of radius [big] about (20, 0), right of the line x = [wall] and
     * above y = 0, outside the circle of radius [small] about (25, 0): at each height the section's moment is that of
     * the run inside the large circle less the run inside the small one, integrated in the angle of each circle so
     * that Simpson's rule meets no root where a circle turns, split where the runs' ends change.
     */
    private fun expected(big: Double = 10.0, small: Double = 5.0, wall: Double = WALL): Double {
        val outer = { y: Double -> WALL + sqrt(max(big * big - y * y, 0.0)) }
        val hole = { y: Double -> sqrt(max(small * small - y * y, 0.0)) }
        val moment = { a: Double, b: Double -> if (b > a) (b * b - a * a) / 2 else 0.0 }
        val at = { y: Double ->
            moment(wall, outer(y)) - if (y < small) moment(max(wall, CENTRE - hole(y)), min(outer(y), CENTRE + hole(y))) else 0.0
        }
        // Where the small circle leaves the large one, and where it crosses the wall.
        var (low, high) = 0.0 to min(small, big)
        repeat(BISECTIONS) {
            val mid = (low + high) / 2
            if (CENTRE + hole(mid) > outer(mid)) low = mid else high = mid
        }
        val crossing = sqrt(max(small * small - (CENTRE - wall) * (CENTRE - wall), 0.0)).takeIf { small > CENTRE - wall }
        val kinks = (listOf(0.0, low) + listOfNotNull(crossing)).filter { it < small }.distinct().sorted() + small
        val across = kinks.zipWithNext().sumOf { (a, b) ->
            simpson(asin(a / small), asin(b / small)) { t -> at(small * sin(t)) * small * cos(t) }
        }
        return 2 * PI * (across + simpson(asin(small / big), PI / 2) { t -> at(big * sin(t)) * big * cos(t) })
    }

    private fun simpson(from: Double, to: Double, f: (Double) -> Double): Double {
        val h = (to - from) / STEPS
        return h / 3 * (f(from) + f(to) + (1 until STEPS).sumOf { (if (it % 2 == 1) 4 else 2) * f(from + it * h) })
    }

    @Test
    fun aRoundMovedIntoTheRingMeetsTheOtherAnewShortOfTheKnifeEdge() {
        assertNear(expected(), checkedProperties(ring).volume, 1e-12)
        val large = Shells.moveFace(ring, FaceName("r.side0"), -0.05).orThrow()
        assertNear(expected(big = 9.95), checkedProperties(large).volume, 1e-12, "the large round moved in:")
        val small = Shells.moveFace(ring, FaceName("r.side2"), -0.05).orThrow()
        assertNear(expected(small = 5.05), checkedProperties(small).volume, 1e-12, "the small round moved in:")
    }

    @Test
    fun movedOutTheRoundsPartAndTheMoveIsRefusedAtTheKnifeEdge() {
        for (face in listOf("r.side0", "r.side2")) {
            val failed = assertIs<Outcome.Failed>(Shells.moveFace(ring, FaceName(face), 0.05), face).failure
            assertTrue("knife edge" in failed.message, "$face: ${failed.message}")
        }
    }

    private companion object {
        const val WALL = 20.0
        const val CENTRE = 25.0
        const val STEPS = 4000
        const val BISECTIONS = 200
    }
}
