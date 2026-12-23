package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet of the rim of one land of a grooved nut, larger than the land is wide, ends in the grooves either side of
 * the land: the rim's circle, carried on by the fillet's size, comes to the next lands across the grooves, and a cut
 * carried that far took of them, several lands each way.
 */
class FilletOfALandBetweenGroovesTest {
    /** A chamfered disc 5 mm round with four half-round grooves 0.05 mm round down its side, 0.075 mm of land between. */
    private fun grooved(): Body {
        val top = SIDE + CHAMFER
        val outline = listOf(Vec2(0.0, 0.0), Vec2(RIM, 0.0), Vec2(RIM, SIDE), Vec2(RIM - CHAMFER, top), Vec2(0.0, top))
        val upright = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val disc = Solids.revolve(Profile.polygon(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Z), upright, 2 * PI, "disc").orThrow()
        return (0 until GROOVES).fold(disc) { cut, index ->
            val at = Vec3(RIM * cos(PITCH * index), RIM * sin(PITCH * index), -1.0)
            Booleans.subtract(cut, Solids.cylinder(GROOVE, 4.0, "groove$index", Frame(at, Vec3.X, Vec3.Y)).orThrow()).orThrow()
        }
    }

    /** The pieces of the rim between the side and the chamfer, by the angle of their middles. */
    private fun rims(body: Body): List<Edge> = body.edges.filter { edge ->
        (edge.curve as? Circle)?.let { abs(it.radius - RIM) <= 1e-9 } == true && abs(edge.midpoint.z - SIDE) <= 1e-9
    }.sortedBy { atan2(it.midpoint.y, it.midpoint.x).let { angle -> if (angle < -PITCH) angle + 2 * PI else angle } }

    @Test
    fun theFilletEndsInTheGroovesBesideItsLand() {
        val body = grooved()
        val lands = rims(body)
        assertEquals(GROOVES, lands.size)
        val made = Blends.fillet(body, listOf(lands[1]), RADIUS, "round").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        assertEquals(GROOVES - 1, rims(made).size)
        // No more goes than the fillet's section along the land and half a groove either side.
        val section = RADIUS * RADIUS * (tan(PI / 8) - PI / 8)
        val taken = MassProperties.of(body).volume - MassProperties.of(made).volume
        assertTrue(taken > 0.0 && taken < section * PITCH * RIM, "taken $taken")
    }

    /** The lands beside it rounded first: the rim's circle passes clear of them, and the blend's own meetings with its faces do not. */
    @Test
    fun theFilletLeavesTheRoundedLandsBesideIt() {
        val body = grooved()
        val lands = rims(body)
        val beside = Blends.fillet(body, listOf(lands[0], lands[2]), SMALL, "beside").orThrow()
        val made = Blends.fillet(beside, listOf(rims(beside).single { it.midpoint.distanceTo(lands[1].midpoint) <= 1e-9 }), RADIUS, "round")
            .orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(beside), Tolerance.DEFAULT).isEmpty())
        val area = { of: Body -> of.faces.filter { it.name.value.startsWith("beside") }.sumOf { abs(it.measure.area) } }
        assertEquals(area(beside), area(made), 1e-9, "the fillets of the lands beside it are as they were")
    }

    private companion object {
        const val RIM = 5.0
        const val SIDE = 1.0
        const val CHAMFER = 0.5
        const val GROOVE = 0.05
        const val GROOVES = 4
        const val RADIUS = 0.5
        const val SMALL = 0.1

        // Grooves 0.1 mm wide with 0.075 mm of land between them, as an angle round the rim.
        const val PITCH = 0.175 / RIM
    }
}
