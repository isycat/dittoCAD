package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * An L-shaped block's top rim blended by more than the radius of its rounded uprights (owner report 376). Round the
 * five corners that turn outwards the straight blends run on and mitre. Inside the elbow the body turns round the
 * rim: the blend's path there is wider than the arc by the blend's own size, and nothing is too tight for it. Every
 * such blend was refused, 26 of 26 in the probe, in words that were false: "the radius of 3 mm is larger than the
 * radius of 2 mm that the edge between p.top and u[p.side0|p.side1] turns round", naming an outward corner, where
 * the elbow was what could not be made. Its arc was taken for one too tight, by its radius alone; and its section,
 * turned about the upright's axis, reached across that axis once the blend was 1.42 times the radius.
 *
 * Each level under the top is the L's sharp outline moved in by the blend's depth there, 900 - 140 d + 4 d² (140 mm
 * round it, five corners out and one in), with the elbow's rounding grown to r + d and each outward corner cut to its
 * own rounding. The volume is summed over the levels by Simpson's rule, either side of the depth where an outward
 * corner's rounding is all cut away and the level's rate breaks.
 */
class ElbowRimTest {
    private val outline = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 15.0), Vec2(20.0, 15.0), Vec2(20.0, 30.0), Vec2(0.0, 30.0))

    /** What a square corner moved in by [moved] keeps beyond a rounding of [r] about an axis [r] within both its sides. */
    private fun beyond(r: Double, moved: Double): Double {
        val from = r - moved
        return if (from <=
            r / sqrt(2.0)
        ) {
            0.0
        } else {
            from * from - (PI * r * r / 4 - r * r * acos(from / r) + from * sqrt(r * r - from * from))
        }
    }

    private fun level(r: Double, moved: Double): Double =
        900.0 - 140.0 * moved + 4 * moved * moved + (r + moved) * (r + moved) * (1 - PI / 4) - OUTWARD * beyond(r, moved)

    private fun simpson(from: Double, to: Double, f: (Double) -> Double): Double {
        val step = (to - from) / PANELS
        val inner = (1 until PANELS).sumOf { k -> f(from + k * step) * if (k % 2 == 1) 4.0 else 2.0 }
        return (f(from) + inner + f(to)) * step / 3
    }

    /** The volume with uprights rounded [r] and the rim blended [size], a fillet where [round]. */
    private fun volume(r: Double, size: Double, round: Boolean): Double {
        val taken = { moved: Double -> level(r, 0.0) - level(r, moved) }
        val gone = r * (1 - 1 / sqrt(2.0))
        val removed = if (round) {
            // A fillet's section at the angle t: moved in `size (1 - sin t)` at the depth `size (1 - cos t)`.
            val slice = { t: Double -> taken(size * (1 - sin(t))) * size * sin(t) }
            val at = asin(1 - gone / size)
            simpson(0.0, at, slice) + simpson(at, PI / 2, slice)
        } else {
            simpson(0.0, gone, taken) + simpson(gone, size, taken)
        }
        return level(r, 0.0) * HEIGHT - removed
    }

    /**
     * Uprights of 0.2, 2 and 3.2 mm, the rim filleted and chamfered by half as much again. At 3.2 mm the elbow's
     * fillet ends on an arc that touches the upright's rounding at its very end, and that end was put 1.5e-7 mm off
     * ("a split face's boundary does not close").
     */
    @Test
    fun anLsLargerRimMitresItsOutwardCornersAndTurnsItsElbow() {
        val body = Solids.extrude(Profile.polygon(outline), Frame.WORLD, HEIGHT, "p").orThrow()
        val uprights = body.edges.filter { it.curve is Line && it.startVertex.position.z != it.endVertex.position.z }
        val cases = listOf(0.2, 2.0, 3.2).flatMap { r -> listOf(r to true, r to false) }
        cases.forEach { (r, round) ->
            val column = Blends.fillet(body, uprights, r, "u").orThrow()
            val rim = column.faceNamed(FaceName("p.top"))!!.edges
            val size = 1.5 * r
            val made = (if (round) Blends.fillet(column, rim, size, "r") else Blends.chamfer(column, rim, size, "c")).orThrow()
            val what = "uprights $r, rim ${if (round) "filleted" else "chamfered"} $size"
            assertNear(volume(r, size, round), checkedProperties(made).volume, what = what)
            if (round) assertEquals(1, made.faces.count { it.surface is Torus }, "$what: the elbow's fillet turns round its upright")
        }
        assertEquals(BODIES, cases.size, "the bodies made")
    }

    private companion object {
        const val HEIGHT = 20.0

        /** The L's corners that turn outwards. */
        const val OUTWARD = 5

        /** The panels of Simpson's rule over a stretch of the blend's depth: its error is far under 1e-9 of a volume. */
        const val PANELS = 2000
        const val BODIES = 6
    }
}
