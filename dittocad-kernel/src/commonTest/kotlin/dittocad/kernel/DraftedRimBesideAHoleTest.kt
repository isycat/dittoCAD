package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val HOLE = 6.0
private const val NEAR = 4.0
private const val GAP = 0.5
private const val ROUND = 1.0
private const val DRAFT = PI / 180.0

/**
 * Report 166 (the Wabeco round plate's top pulled up 534 to 558 mm): a hole drafted one degree, its top rim rounded,
 * with another hole coming within the round's width of it. The round's ball reaches the other hole's rim, so it is
 * cut, not swept, by a cutter turned the whole way round the rim; for some heights the turn came out as nothing, as
 * the last bit of rounding fell, and the cut was refused as unclassifiable. At every height it is built: what it takes
 * is no more than the round takes with no hole beside it, the other hole having taken some of that already.
 */
class DraftedRimBesideAHoleTest {
    @Test
    fun aDraftedRimRoundedBesideAHoleIsBuiltAtEveryHeight() {
        listOf(10.0, 10.37, 11.11, 12.59, 14.07).forEach { high ->
            val alone = holed(high, beside = false)
            val holed = holed(high, beside = true)
            val taken = alone.properties.volume - rounded(alone, high).properties.volume
            val made = rounded(holed, high)
            assertEquals(emptyList(), BodyCheck.findings(made).map { it.message }, "$high tall: the check")
            val here = holed.properties.volume - made.properties.volume
            assertTrue(here > 0.0 && here <= taken + 1e-9, "$high tall: the round takes $here, alone $taken")
        }
    }

    /** A plate [high] tall with a hole drafted [DRAFT] through it and, where [beside], another [GAP] from it at the top. */
    private fun holed(high: Double, beside: Boolean): Body {
        val plate = box(40.0, 40.0, high, Vec3(-20.0, -20.0, 0.0), "plate")
        val tool = cylinder(HOLE, high + 2.0, Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y), "hole")
        val wall = tool.faces.filter { it.surface !is Plane }.map { it.name }.toSet()
        val drafted = Shells.draft(tool, wall, DRAFT, Frame(Vec3.ZERO, Vec3.X, -Vec3.Y)).orThrow()
        val one = Booleans.subtract(plate, drafted).orThrow()
        if (!beside) return one
        val at = Vec3(HOLE + high * tan(DRAFT) + GAP + NEAR, 0.0, -1.0)
        return Booleans.subtract(one, cylinder(NEAR, high + 2.0, Frame(at, Vec3.X, Vec3.Y), "near")).orThrow()
    }

    /** [body] with the drafted hole's top rim rounded [ROUND]. */
    private fun rounded(body: Body, high: Double): Body {
        val rim = body.edges.filter { edge ->
            (edge.curve as? Circle)?.let { abs(it.frame.origin.z - high) < 1e-9 && abs(it.frame.origin.x) < 1e-9 } == true
        }
        return Blends.fillet(body, rim, ROUND, "round").orThrow()
    }
}
