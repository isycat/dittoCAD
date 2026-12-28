package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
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
 * five corners that turn outwards the fillet and the chamfer each come to a point between the straight
 * runs ([dittocad.kernel.blend.UprightsUnder]). Inside the elbow the body turns round the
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
     * from, sharp at the outward corners and round the elbow an arc that widens with it, less what the shrinking arc takes
     * at each outward corner ([MatrixSweep.takenAtEachCorner]).
     */
    private fun filleted(r: Double, size: Double): Double {
        val area = 900.0 + r * r * (1 - PI / 4)
        val length = SIDES.sum() - 2 * r + PI / 2 * r
        val taken = length * size * size * (1 - PI / 4) - (OUTWARD - PI / 4) * size * size * size * (5.0 / 3 - PI / 2)
        return area * HEIGHT - taken - OUTWARD * square.takenAtEachCorner(r, size)
    }

    /**
     * The volume with uprights rounded [r] and the rim chamfered [size]: by the outline each level of the chamfer stands in
     * from, sharp at the outward corners and round the elbow an arc that widens with it, less what the rounds of r take at
     * each outward corner, up its upright and on between the chamfers ([MatrixSweep.roundsTaken]).
     */
    private fun chamfered(r: Double, size: Double): Double {
        val area = 900.0 + r * r * (1 - PI / 4)
        val length = SIDES.sum() - 2 * r + PI / 2 * r
        val taken = length * size * size / 2 - (OUTWARD - PI / 4) * size * size * size / 3
        return area * HEIGHT - taken - OUTWARD * MatrixSweep.roundsTaken(PI / 4, r, HEIGHT, size)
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
            val expected = if (round) filleted(r, size) else chamfered(r, size)
            assertNear(expected, checkedProperties(made).volume, what = what)
            if (round) {
                val tori = made.faces.mapNotNull { it.surface as? Torus }
                assertEquals(OUTWARD + 1, tori.size, "$what: one torus at each upright")
                assertNear(r + size, tori.single { it.major > 0.0 }.major, what = "$what: the elbow widens")
                tori.filter { it.major <= 0.0 }.forEach { assertNear(r - size, it.major, what = "$what: the corner narrows") }
            } else {
                val cones = made.faces.mapNotNull { it.surface as? Cone }
                assertEquals(OUTWARD + 1, cones.size, "$what: one cone at each upright")
                val tips = cones.map { it.frame.origin - it.frame.z * (it.radius / it.slope) }
                assertEquals(OUTWARD, tips.count { it.z > HEIGHT - size }, "$what: only the outward corners reach a tip")
            }
        }
        assertEquals(BODIES, cases.size, "the bodies made")
    }

    private companion object {
        const val HEIGHT = 20.0

        /** The L's corners that turn outwards. */
        const val OUTWARD = 5

        val SIDES = listOf(40.0, 15.0, 20.0, 15.0, 20.0, 30.0)
        const val BODIES = 6
    }
}
