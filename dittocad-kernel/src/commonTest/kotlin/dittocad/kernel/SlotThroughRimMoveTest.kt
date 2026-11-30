package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

private const val RADIUS = 20.0
private const val HIGH = 10.0
private const val HALF_WIDTH = 3.0
private const val SLOT_FROM = 6.0
private const val SLOT_TO = 14.0
private const val ROUND = 1.0
private const val ROUNDED_FROM = 8.0

// The slots' draft, seven degrees: they widen upwards.
private const val DRAFT = 7.0 * PI / 180.0

/**
 * Report 166 (the Wabeco round plate's top pulled up 825 mm): slots through a disc, their walls and round ends drafted
 * to widen upwards, the top pulled up so far that the slots' ends come out through the disc's wall. The slots' faces
 * and the disc's wall then meet differently, and the move was refused at every distance past where they first touch.
 * Pulled any distance, the disc is the one built that tall with the same slots, drafted about the same plane: they break
 * out through its wall, and nothing is refused.
 */
class SlotThroughRimMoveTest {
    @Test
    fun theTopPulledPastWhereTheSlotsBreakOutIsTheDiscBuiltThatTall() {
        val body = slotted(HIGH)
        val top = topOf(body, HIGH)
        // The slots' ends reach the wall a little over 24 mm up; the furthest pull is ten times the disc's height.
        listOf(5.0, 20.0, 40.0, 100.0).forEach { by ->
            val moved = Shells.moveFace(body, top, by).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "pulled $by: the check")
            assertNear(slotted(HIGH + by).properties.volume, moved.properties.volume, 1e-9, "pulled $by, beside one built so:")
        }
    }

    /**
     * The slots' rims on the top rounded: pulled past where the slots break out, each rim's round runs out through the
     * disc's wall with the slot, cut off by the wall, as it is on the disc built that tall and rounded so. Such a round
     * was refused, its ends having no round beside them to hand on to.
     */
    @Test
    fun theSlotsRoundedAlongTheTopAreRoundedStillPastWhereTheyBreakOut() {
        val body = rounded(HIGH)
        // The slots' ends reach the wall a little over 24 mm up; their inner ends, from further out, meet past 40 mm.
        listOf(20.0, 25.0).forEach { by ->
            val moved = Shells.moveFace(body, topOf(body, HIGH), by).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "pulled $by: the check")
            assertNear(rounded(HIGH + by).properties.volume, moved.properties.volume, 1e-9, "pulled $by, beside one built so:")
        }
    }

    /** [slotted] with the slots from [ROUNDED_FROM] and their rims on its top rounded [ROUND]. */
    private fun rounded(high: Double): Body {
        val body = slotted(high, ROUNDED_FROM)
        val top = checkNotNull(body.faceNamed(topOf(body, high)))
        val rims = top.edges.filter { edge -> body.facesOn(edge).none { it !== top && it.name.value.startsWith("disc.") } }
        return Blends.fillet(body, rims, ROUND, "round").orThrow()
    }

    /** The top face of [body], [high] up. */
    private fun topOf(body: Body, high: Double): FaceName =
        body.faces.single { face -> face.surface is Plane && face.edges.all { abs(it.midpoint.z - high) < 1e-9 } }.name

    /**
     * A disc [high] tall less two slots through it either side of its middle, each cut by a tool whose walls and ends are
     * drafted [DRAFT] about the disc's bottom to widen upwards, their inner ends [from] its middle: the same slots,
     * however tall the disc.
     */
    private fun slotted(high: Double, from: Double = SLOT_FROM): Body =
        listOf(1.0, -1.0).foldIndexed(cylinder(RADIUS, high, name = "disc")) { index, made, side ->
            val outline = ProfileLoop.Path(
                Vec2(side * from, -HALF_WIDTH),
                listOf(
                    Segment.LineTo(Vec2(side * SLOT_TO, -HALF_WIDTH)),
                    Segment.ArcTo(Vec2(side * SLOT_TO, HALF_WIDTH), Vec2(side * SLOT_TO, 0.0), counterclockwise = side > 0.0),
                    Segment.LineTo(Vec2(side * from, HALF_WIDTH)),
                    Segment.ArcTo(Vec2(side * from, -HALF_WIDTH), Vec2(side * from, 0.0), counterclockwise = side > 0.0),
                ),
            )
            val tool = Solids.extrude(Profile(outline), Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y), high + 2.0, "s$index").orThrow()
            // Its walls and ends: all but its flat top and bottom.
            val sides = tool.faces.filter { face ->
                (face.surface as? Plane)?.let { abs(it.frame.z.z) < 0.5 } ?: true
            }.map { it.name }.toSet()
            // An outside narrows along the draft's pull: pulled down, the tool widens upwards.
            val drafted = Shells.draft(tool, sides, DRAFT, Frame(Vec3.ZERO, Vec3.X, -Vec3.Y)).orThrow()
            Booleans.subtract(made, drafted).orThrow()
        }
}
