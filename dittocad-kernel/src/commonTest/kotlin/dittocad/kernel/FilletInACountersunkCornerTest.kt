package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.showsCutter
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A fillet of a hexagon hole's upright corner, where the countersink that opens the hole into a round bore leaves only
 * a sliver of the bore's floor over the corner: what fills the corner is trimmed by the countersink and buries the
 * sliver. It ended level with the sliver, a ledge standing out into the countersink.
 */
class FilletInACountersunkCornerTest {
    private val across = FLAT / cos(PI / 6)

    private fun hole(): Body {
        val block = Solids.box(Vec3(30.0, 30.0, 20.0), "block", Frame(Vec3(-15.0, -15.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val hexagon = Profile.polygon((0..5).map { Vec2(across * cos(it * PI / 3), across * sin(it * PI / 3)) })
        val pocket = Solids.extrude(hexagon, Frame(Vec3(0.0, 0.0, FLOOR), Vec3.X, Vec3.Y), TOP - FLOOR, "pocket").orThrow()
        val opening = Profile.polygon(
            listOf(Vec2(0.0, TOP - 1.0), Vec2(FLAT, TOP - 1.0), Vec2(FLAT + 1.0, TOP), Vec2(FLAT + 1.0, 21.0), Vec2(0.0, 21.0)),
        )
        val bore = Solids.revolve(
            opening,
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "bore",
        ).orThrow()
        return Booleans.subtract(Booleans.subtract(block, pocket).orThrow(), bore).orThrow()
    }

    @Test
    fun whatFillsTheCornerFollowsTheCountersink() {
        val body = hole()
        val corner = body.edges.single { edge ->
            edge.curve is Line && abs(edge.midpoint.x - across) <= 1e-9 && abs(edge.midpoint.y) <= 1e-9
        }
        val made = Blends.filletMade(body, listOf(corner), 0.5, "round").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        assertEquals(FILLED, MassProperties.of(made).volume - MassProperties.of(body).volume, FILLED / 1000)
        assertFalse(made.showsCutter(body, "round"), "a ledge is left: ${made.faces.map { it.name }}")
    }

    private companion object {
        /** Half the hexagon's width across its flats, where the countersink starts. */
        const val FLAT = 6.75
        const val FLOOR = 5.0
        const val TOP = 15.0

        // The corner's section between its walls and the ball, summed from the floor up to the countersink.
        const val FILLED = 0.134116
    }
}
