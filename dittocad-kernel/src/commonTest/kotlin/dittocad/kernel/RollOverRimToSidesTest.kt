package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

private const val ACROSS = 17.32
private const val LONG = 20.0
private const val WALL = 12.1875
private const val STEP = 0.4
private const val SLOPE = 20.0 * PI / 180
private const val OUT = 16.0
private const val ROUND = 0.475

/**
 * A hexagonal bar's end with a low step along one face (Wabeco Bras 350's end, its fillet made 1.4 times larger): a wall
 * 0.4 high stands over a floor falling away 20 degrees to the bar's face, and the edge between them is filleted. A fillet
 * whose contact on the wall would lie above the wall's top rolls over the top instead, and at each end of the step it
 * is cut by the bar's slanted side faces, as a fillet of the same section run along the whole step and cut by the bar.
 */
class RollOverRimToSidesTest {
    private val floor = Vec2(cos(SLOPE), -sin(SLOPE))
    private val up = Vec2(sin(SLOPE), cos(SLOPE))
    private val corner = Vec2(WALL, -STEP)
    private val rim = Vec2(WALL, 0.0)

    /** The bar: a hexagon 17.32 to its corners round z, from z = -20 up to its end at z = 0. */
    private fun bar(): Body = Solids.extrude(
        Profile.polygon((0 until 6).map { Vec2(ACROSS * cos(it * PI / 3), ACROSS * sin(it * PI / 3)) }),
        Frame(Vec3(0.0, 0.0, -LONG), Vec3.X, Vec3.Y),
        LONG,
        "bar",
    ).orThrow()

    /** A solid along x of the section [points] in the y-z plane, held by straight sides and, where given, one arc. */
    private fun alongX(loop: ProfileLoop.Path, name: String): Body =
        Solids.extrude(Profile(loop), Frame(Vec3(-2 * ACROSS, 0.0, 0.0), Vec3.Y, Vec3.Z), 4 * ACROSS, name).orThrow()

    /** The bar with the step cut along its end: the wall at y = 12.1875 down 0.4, the floor falling 20 degrees to y = 16. */
    private fun stepped(): Body {
        val down = Vec2(OUT, -STEP - tan(SLOPE) * (OUT - WALL))
        val cut = ProfileLoop.Path(Vec2(WALL, 1.0), listOf(corner, down, Vec2(OUT, 1.0), Vec2(WALL, 1.0)).map(Segment::LineTo))
        return Booleans.subtract(bar(), alongX(cut, "step")).orThrow()
    }

    private fun Vec2.dot(other: Vec2): Double = x * other.x + y * other.y

    /**
     * The section a fillet of [radius] fills in the step's corner: its ball touches the floor and the wall, or, where it
     * would touch the wall above its top, passes through the top's edge instead.
     */
    private fun section(radius: Double): ProfileLoop.Path {
        // A radius off the wall and off the floor.
        val inCorner = Vec2(WALL + radius, -STEP + radius * (1.0 - sin(SLOPE)) / cos(SLOPE))
        val centre = if (inCorner.y <= 0.0) {
            inCorner
        } else {
            // Along the floor s from the corner, a radius up: |corner + floor s + up r - rim| = r.
            val q = corner + up * radius - rim
            val b = floor.dot(q)
            val s = -b + sqrt(b * b - (q.dot(q) - radius * radius))
            corner + floor * s + up * radius
        }
        val onWall = if (inCorner.y <= 0.0) Vec2(WALL, centre.y) else rim
        val onFloor = centre - up * radius
        val turn = (onWall - centre).let { a -> (onFloor - centre).let { b -> a.x * b.y - a.y * b.x } }
        return ProfileLoop.Path(corner, listOf(Segment.LineTo(onWall), Segment.ArcTo(onFloor, centre, turn > 0.0), Segment.LineTo(corner)))
    }

    @Test
    fun theFilletRollsOverTheWallsTopAndIsCutByTheBarsSides() {
        val step = stepped()
        assertEquals(emptyList(), BodyCheck.findings(step), "a sound step")
        val edge = step.edges.single { it.curve is Line && abs(it.midpoint.y - WALL) < 1e-9 && abs(it.midpoint.z + STEP) < 1e-9 }
        listOf(0.6, 1.0, 1.4).map { ROUND * it }.forEach { radius ->
            val filleted = Blends.fillet(step, listOf(edge), radius, "round").orThrow()
            assertEquals(emptyList(), BodyCheck.findings(filleted), "a sound solid at $radius")
            val filled = Booleans.intersect(bar(), alongX(section(radius), "fill")).orThrow()
            assertNear(step.properties.volume + filled.properties.volume, filleted.properties.volume, 1e-9, "volume at $radius:")
        }
    }
}
