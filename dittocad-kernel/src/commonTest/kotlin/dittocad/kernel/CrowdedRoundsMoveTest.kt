package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val RADIUS = 20.0
private const val HOLE = 2.0
private const val HALF_WIDTH = 3.0
private const val SLOT_FROM = 8.0
private const val SLOT_TO = 14.0
private const val ROUND = 1.0
private const val HIGH = 3.0

// The hole's and the slots' draft, seven degrees: they widen upwards.
private const val DRAFT = 7.0 * PI / 180.0

/**
 * Report 166 (the Wabeco round plate's top pulled up 534 mm and on): a disc with a hole through its middle and a slot
 * either side, all drafted to widen upwards, every rim on its top rounded. Pulled up, the slots' inner ends come
 * nearer the hole than their rounds are wide (past 4 mm up), then run into it (past 12 mm), parting the top in two,
 * then out through the disc's wall (past 24 mm). Put back one after the other, the slots' rounds ran into the hole's
 * and were refused; once the top was parted they were left off, and the disc came back with its slots sharp. At each
 * height the disc is the one built that tall and rounded so, and every round it had is still there.
 */
class CrowdedRoundsMoveTest {
    @Test
    fun roundsCrowdedOrPartedByAPullAreAllPutBack() {
        val body = rounded(HIGH)
        val rounds = body.faces.map { it.name.value }.filter { it.startsWith("round") }
        listOf(5.0, 9.0, 12.0, 27.0).forEach { by ->
            val moved = Shells.moveFace(body, tops(body, HIGH).single().name, by).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "pulled $by: the check")
            assertNear(rounded(HIGH + by).properties.volume, moved.properties.volume, 1e-9, "pulled $by, beside one built so:")
            val names = moved.faces.map { it.name.value.substringBefore('#') }.toSet()
            assertTrue(rounds.all { it in names }, "pulled $by: rounds left off: ${rounds.filterNot { it in names }}")
        }
    }

    /**
     * Pulled far, the slots' drafted ends meet the disc's wall along its lines, by formula, where they were searched for
     * in cells and, pulled metres on the Wabeco plate, ran out of them. Pulled on past where the hole widening up reaches
     * the disc's wall, 146.6 up, nothing of the top is left, and the move is refused saying so.
     */
    @Test
    fun aTopPulledFarIsBuiltUntilTheDraftedWallsCloseOverIt() {
        val body = slotted(HIGH)
        val top = tops(body, HIGH).single().name
        val by = 120.0
        val moved = Shells.moveFace(body, top, by).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "pulled $by: the check")
        assertNear(slotted(HIGH + by).properties.volume, moved.properties.volume, 1e-9, "pulled $by, beside one built so:")
        val refused = assertIs<Outcome.Failed>(Shells.moveFace(body, top, 160.0))
        assertTrue(refused.failure.message.startsWith("moved out 160 mm, the walls"), refused.failure.message)
    }

    /** The top faces of [body], [high] up. */
    private fun tops(body: Body, high: Double): List<Face> =
        body.faces.filter { face -> face.surface is Plane && face.edges.all { abs(it.midpoint.z - high) < 1e-9 } }

    /** [slotted] with every rim on its top but the disc's own rounded [ROUND]. */
    private fun rounded(high: Double): Body {
        val body = slotted(high)
        val tops = tops(body, high)
        val rims = tops.flatMap { it.edges }.filter { edge -> body.facesOn(edge).none { it !in tops && it.name.value.startsWith("disc.") } }
        return Blends.fillet(body, rims, ROUND, "round").orThrow()
    }

    /** [tool] with its walls drafted [DRAFT] about the disc's bottom to widen upwards. */
    private fun drafted(tool: Body): Body {
        val walls = tool.faces.filter { face -> (face.surface as? Plane)?.let { abs(it.frame.z.z) < 0.5 } ?: true }.map { it.name }
        return Shells.draft(tool, walls.toSet(), DRAFT, Frame(Vec3.ZERO, Vec3.X, -Vec3.Y)).orThrow()
    }

    /** A disc [high] tall less a drafted hole through its middle and a drafted slot either side: the same, however tall. */
    private fun slotted(high: Double): Body {
        val below = Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y)
        val holed = Booleans.subtract(cylinder(RADIUS, high, name = "disc"), drafted(cylinder(HOLE, high + 2.0, below, "hole"))).orThrow()
        return listOf(1.0, -1.0).foldIndexed(holed) { index, made, side ->
            val outline = ProfileLoop.Path(
                Vec2(side * SLOT_FROM, -HALF_WIDTH),
                listOf(
                    Segment.LineTo(Vec2(side * SLOT_TO, -HALF_WIDTH)),
                    Segment.ArcTo(Vec2(side * SLOT_TO, HALF_WIDTH), Vec2(side * SLOT_TO, 0.0), counterclockwise = side > 0.0),
                    Segment.LineTo(Vec2(side * SLOT_FROM, HALF_WIDTH)),
                    Segment.ArcTo(Vec2(side * SLOT_FROM, -HALF_WIDTH), Vec2(side * SLOT_FROM, 0.0), counterclockwise = side > 0.0),
                ),
            )
            Booleans.subtract(made, drafted(Solids.extrude(Profile(outline), below, high + 2.0, "s$index").orThrow())).orThrow()
        }
    }
}
