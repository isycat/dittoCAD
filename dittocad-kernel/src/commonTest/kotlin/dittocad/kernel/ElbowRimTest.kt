package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.Ease
import dittocad.kernel.blend.EasedStretch
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Easing
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * An L-shaped block's top rim blended by more than the radius of its rounded uprights (owner report 376). Round the
 * five corners that turn outwards the straight blends ease down to the uprights' radius. Inside the elbow the body turns round the
 * rim: the blend's path there is wider than the arc by the blend's own size, and nothing is too tight for it. Every
 * such blend was refused, 26 of 26 in the probe, in words that were false: "the radius of 3 mm is larger than the
 * radius of 2 mm that the edge between p.top and u[p.side0|p.side1] turns round", naming an outward corner, where
 * the elbow was what could not be made. Its arc was taken for one too tight, by its radius alone; and its section,
 * turned about the upright's axis, reached across that axis once the blend was 1.42 times the radius.
 *
 * Round the outward corners the blend eases down to the uprights' radius as it comes to them ([dittocad.kernel.blend.EasedCorner]).
 */
class ElbowRimTest {
    private val outline = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 15.0), Vec2(20.0, 15.0), Vec2(20.0, 30.0), Vec2(0.0, 30.0))

    /** A blend's section of [size], a fillet's where [round], and how far its centroid lies from the upright face. */
    private fun section(size: Double, round: Boolean) = if (round) size * size * (1 - PI / 4) else size * size / 2

    private fun fromWall(size: Double, round: Boolean) = if (round) size * (5.0 / 6 - PI / 4) / (1 - PI / 4) else size / 3

    /**
     * The volume with uprights rounded [r] and the rim blended [size], a fillet where [round]; null where a side's
     * straight run is too short for the blend to ease down to the uprights' radius at an outward corner. Along each run
     * the blend takes its section; at each end at an outward corner, over a stretch as long as the kernel's rule has it ([EasedStretch.lengthFor]), within half
     * 0.45 of the run where its other end eases too, else the whole run, what the blend easing down to r takes ([MatrixSweep.easedTaken]); round each outward corner the ball of
     * r's section turned a quarter about the upright's axis, and round the elbow the blend's own, by Pappus.
     */
    private fun volume(r: Double, size: Double, round: Boolean): Double? {
        val runs = SIDES.map { it - 2 * r }
        val easings = runs.zip(OUTWARD_ENDS).map { (run, outward) ->
            EasedStretch.lengthFor(
                Ease(
                    size,
                    r,
                    run * if (outward == 2) SHARED else 1.0,
                ),
            )
        }
        if (easings.any { !Easing(size, r, 0.0, it).keepsCirclesApart(1.0) }) return null
        val ends = OUTWARD_ENDS.zip(runs.zip(easings)).sumOf { (outward, run) ->
            val (_, easing) = run
            outward * (MatrixSweep.easedTaken(easing, size, r, round) - easing * section(size, round))
        }
        val removed = runs.sum() * section(size, round) + ends +
            OUTWARD * PI / 2 * (r - fromWall(r, round)) * section(r, round) +
            PI / 2 * (r + fromWall(size, round)) * section(size, round)
        return (900.0 - (OUTWARD - 1) * r * r * (1 - PI / 4)) * HEIGHT - removed
    }

    /**
     * Uprights of 0.2, 2 and 3 mm, the rim filleted and chamfered by half as much again. At 3 mm the 15 mm sides are
     * as short as lets the blend ease down at both their ends. (At 3.2 mm, mitred, the elbow's fillet once ended on an
     * arc that touched the upright's rounding at its very end, put 1.5e-7 mm off: "a split face's boundary does not
     * close".)
     */
    @Test
    fun anLsLargerRimEasesAtItsOutwardCornersAndTurnsItsElbow() {
        val body = Solids.extrude(Profile.polygon(outline), Frame.WORLD, HEIGHT, "p").orThrow()
        val uprights = body.edges.filter { it.curve is Line && it.startVertex.position.z != it.endVertex.position.z }
        val cases = listOf(0.2, 2.0, 3.0).flatMap { r -> listOf(r to true, r to false) }
        cases.forEach { (r, round) ->
            val column = Blends.fillet(body, uprights, r, "u").orThrow()
            val rim = column.faceNamed(FaceName("p.top"))!!.edges
            val size = 1.5 * r
            val made = (if (round) Blends.fillet(column, rim, size, "r") else Blends.chamfer(column, rim, size, "c")).orThrow()
            val what = "uprights $r, rim ${if (round) "filleted" else "chamfered"} $size"
            assertNear(checkNotNull(volume(r, size, round)) { what }, checkedProperties(made).volume, what = what)
            if (round) assertEquals(1, made.faces.count { it.surface is Torus }, "$what: the elbow's fillet turns round its upright")
        }
        assertEquals(BODIES, cases.size, "the bodies made")
    }

    private companion object {
        const val HEIGHT = 20.0

        /** The L's corners that turn outwards. */
        const val OUTWARD = 5

        /** The L's sides, from the corner at the origin round, and how many of each one's ends are at an outward corner. */
        val SIDES = listOf(40.0, 15.0, 20.0, 15.0, 20.0, 30.0)
        val OUTWARD_ENDS = listOf(2, 2, 1, 1, 2, 2)
        const val SHARED = 0.45
        const val BODIES = 6
    }
}
