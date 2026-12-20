package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals

private const val HALF_WIDTH = 5.5
private const val LENGTH = 30.0
private const val DEPTH = 8.0
private const val FLOOR_ROUND = 1.0

// The slot's draft, seven degrees.
private const val DRAFT = 7.0 * PI / 180.0

/**
 * A drafted slot sunk into a block: two flat walls leaning apart and a round end at each, half a cone, that runs
 * smoothly into both (a pocket in the reference Wabeco assembly). Moved alone, an end no longer touched its walls along their
 * shared line: "faces that meet smoothly moved by different distances". As a slot's round bottom does, it moves with
 * the walls it runs into, the slot that much wider or narrower all round: the slot built so, its draft the same.
 */
class DraftedSlotEndMoveTest {
    @Test
    fun theEndMovesWithItsWallsEitherWay() = movesWithItsWalls(rounded = false)

    /** The fillet round the slot's floor is no part of the slot: it is rolled again, and the floor stays. */
    @Test
    fun theEndMovesWithItsWallsOverARoundedFloor() = movesWithItsWalls(rounded = true)

    private fun movesWithItsWalls(rounded: Boolean) {
        val body = slotted(HALF_WIDTH, rounded)
        val end = body.faces.first { it.surface is Cone }
        for (by in listOf(-0.05, 0.05, 0.5)) {
            val moved = Shells.moveFace(body, end.name, by).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "moved $by: the check")
            // Out along the end's normal, into the slot: narrower all round, by the move across the draft at the top.
            val built = slotted(HALF_WIDTH - by / cos(DRAFT), rounded)
            assertNear(built.properties.volume, moved.properties.volume, 1e-9, "moved $by, beside one built so:")
        }
    }

    /** The block with the slot, [half] wide each way at its top, its walls and ends drafted [DRAFT], its floor [rounded] [FLOOR_ROUND]. */
    private fun slotted(half: Double, rounded: Boolean = false): Body {
        val block = Solids.box(Vec3(60.0, 40.0, 20.0), "a", Frame(Vec3(-15.0, -20.0, -20.0), Vec3.X, Vec3.Y)).orThrow()
        val outline = ProfileLoop.Path(
            Vec2(0.0, -half),
            listOf(
                Segment.LineTo(Vec2(LENGTH, -half)),
                Segment.ArcTo(Vec2(LENGTH, half), Vec2(LENGTH, 0.0), counterclockwise = true),
                Segment.LineTo(Vec2(0.0, half)),
                Segment.ArcTo(Vec2(0.0, -half), Vec2(0.0, 0.0), counterclockwise = true),
            ),
        )
        val slot = Solids.extrude(Profile(outline), Frame(Vec3(0.0, 0.0, -DEPTH), Vec3.X, Vec3.Y), DEPTH + 1.0, "s").orThrow()
        val cut = Booleans.subtract(block, slot).orThrow()
        // The slot's walls and ends, the faces the slot's sides cut: all but its floor.
        val sides = cut.faces.filter { face ->
            face.name.value.startsWith("s.") && (face.surface as? Plane)?.let { abs(it.frame.z.z) > 0.5 } != true
        }.map { it.name }.toSet()
        val drafted = Shells.draft(cut, sides, DRAFT, Frame(Vec3.ZERO, Vec3.X, Vec3.Y)).orThrow()
        if (!rounded) return drafted
        val floor = drafted.faces.single { it.name.value == "s.bottom" }
        return Blends.fillet(drafted, floor.edges, FLOOR_ROUND, "r").orThrow()
    }
}
