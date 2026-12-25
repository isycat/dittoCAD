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
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * An L-shaped block's top rim blended by more than the radius of its rounded uprights (regression case 376). Round the
 * five corners that turn outwards a fillet keeps its size, a ball of the uprights' radius rolling on between its straight
 * runs ([dittocad.kernel.blend.UprightsUnder]), and a chamfer eases down to the uprights' radius. Inside the elbow the body turns round the
 * rim: the blend's path there is wider than the arc by the blend's own size, and nothing is too tight for it. Every
 * such blend was refused, 26 of 26 in the probe, in words that were false: "the radius of 3 mm is larger than the
 * radius of 2 mm that the edge between p.top and u[p.side0|p.side1] turns round", naming an outward corner, where
 * the elbow was what could not be made. Its arc was taken for one too tight, by its radius alone; and its section,
 * turned about the upright's axis, reached across that axis once the blend was 1.42 times the radius.
 */
class ElbowRimTest {
    private val square = MatrixSweep("block", MatrixSweep.SHAPES.getValue("block"))
    private val outline = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 15.0), Vec2(20.0, 15.0), Vec2(20.0, 30.0), Vec2(0.0, 30.0))

    /**
     * The volume with uprights rounded [r] and the rim filleted [size]: by the outline each level of the fillet stands in
     * from, sharp at the outward corners and round the elbow an arc that widens with it, less what the ball of r takes at
     * each outward corner, rolling up its upright and on between the fillets ([MatrixSweep.takenAtEachCorner]).
     */
    private fun filleted(r: Double, size: Double): Double {
        val area = 900.0 + r * r * (1 - PI / 4)
        val length = SIDES.sum() - 2 * r + PI / 2 * r
        val taken = length * size * size * (1 - PI / 4) - (OUTWARD - PI / 4) * size * size * size * (5.0 / 3 - PI / 2)
        return area * HEIGHT - taken - OUTWARD * square.takenAtEachCorner(r, size)
    }

    /**
     * The volume with uprights rounded [r] and the rim chamfered [size]; null where a side's straight run is too short for
     * the chamfer to ease down to the uprights' radius at an outward corner. Along each run the chamfer takes its
     * section; at each end at an outward corner, over a stretch as long as the kernel's rule has it
     * ([EasedStretch.lengthFor]), within 0.45 of the run where its other end eases too, else the whole run, what the
     * chamfer easing down to r takes ([MatrixSweep.easedTaken]); round each outward corner the cone of r's section turned
     * a quarter about the upright's axis, and round the elbow the chamfer's own, by Pappus.
     */
    private fun chamfered(r: Double, size: Double): Double? {
        val runs = SIDES.map { it - 2 * r }
        // Round a corner both sides' easings are one length, as the shorter side has room for.
        val easings = OUTWARD_CORNERS.flatMap { corner ->
            val pair = listOf(corner, (corner + 1) % runs.size)
            pair.map { side ->
                val room = runs[side] * if (OUTWARD_ENDS[side] == 2) SHARED else 1.0
                EasedStretch.lengthFor(Ease(size, r, room, roundRoom = pair.minOf(runs::get) * SHARED))
            }
        }
        if (easings.any { !Easing(size, r, 0.0, it).keepsCirclesApart(1.0) }) return null
        val ends = easings.sumOf { MatrixSweep.easedTaken(it, size, r, false) - it * size * size / 2 }
        val corners = OUTWARD * PI / 2 * (r - r / 3) * r * r / 2 + PI / 2 * (r + size / 3) * size * size / 2
        val removed = runs.sum() * size * size / 2 + ends + corners
        return (900.0 - (OUTWARD - 1) * r * r * (1 - PI / 4)) * HEIGHT - removed
    }

    /**
     * Uprights of 0.2, 2 and 3 mm, the rim filleted and chamfered by half as much again. (At 3.2 mm, mitred, the elbow's fillet once ended on an
     * arc that touched the upright's rounding at its very end, put 1.5e-7 mm off: "a split face's boundary does not
     * close".)
     */
    @Test
    fun anLsLargerRimHoldsItsVolumeAndTurnsItsElbow() {
        val body = Solids.extrude(Profile.polygon(outline), Frame.WORLD, HEIGHT, "p").orThrow()
        val uprights = body.edges.filter { it.curve is Line && it.startVertex.position.z != it.endVertex.position.z }
        val cases = listOf(0.2, 2.0, 3.0).flatMap { r -> listOf(r to true, r to false) }
        cases.forEach { (r, round) ->
            val column = Blends.fillet(body, uprights, r, "u").orThrow()
            val rim = column.faceNamed(FaceName("p.top"))!!.edges
            val size = 1.5 * r
            val made = (if (round) Blends.fillet(column, rim, size, "r") else Blends.chamfer(column, rim, size, "c")).orThrow()
            val what = "uprights $r, rim ${if (round) "filleted" else "chamfered"} $size"
            val expected = checkNotNull(if (round) filleted(r, size) else chamfered(r, size)) { what }
            assertNear(expected, checkedProperties(made).volume, what = what)
            if (round) assertEquals(1, made.faces.count { it.surface is Torus }, "$what: the elbow's fillet turns round its upright")
        }
        assertEquals(BODIES, cases.size, "the bodies made")
    }

    private companion object {
        const val HEIGHT = 20.0

        /** The L's corners that turn outwards. */
        const val OUTWARD = 5

        val SIDES = listOf(40.0, 15.0, 20.0, 15.0, 20.0, 30.0)
        val OUTWARD_ENDS = listOf(2, 2, 1, 1, 2, 2)

        /** The sides whose far end is at an outward corner. */
        val OUTWARD_CORNERS = listOf(0, 1, 3, 4, 5)
        const val SHARED = 0.45
        const val BODIES = 6
    }
}
