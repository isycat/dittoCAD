package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val HALF_WIDTH = 12.5
private const val DEPTH = 25.0
private const val LENGTH = 40.0

/**
 * A U-slot down into a block: two flat walls and a round bottom between them, which runs smoothly into both. Moved
 * alone, the round no longer touched its walls and the corners round it met nowhere; made another size as a fillet,
 * it could not be, filling the whole way between them (a NIST part's slot, report 405: "the offsets of the faces round
 * a corner do not meet at one point"). It moves with the walls it runs into, the slot made wider or narrower all round.
 */
class SlotRoundMoveTest {
    private val slotted: Body = run {
        val block = Solids.box(Vec3(80.0, 60.0, 40.0), "block", Frame(Vec3(-40.0, 0.0, -40.0), Vec3.X, Vec3.Y)).orThrow()
        val walls = Solids.box(
            Vec3(2 * HALF_WIDTH, LENGTH, 30.0),
            "walls",
            Frame(Vec3(-HALF_WIDTH, 10.0, -DEPTH), Vec3.X, Vec3.Y),
        ).orThrow()
        val bottom = Solids.cylinder(HALF_WIDTH, LENGTH, "bottom", Frame(Vec3(0.0, 10.0 + LENGTH, -DEPTH), Vec3.X, Vec3.Z)).orThrow()
        Booleans.subtract(block, Booleans.union(walls, bottom).orThrow()).orThrow()
    }

    /** The slot's section, walls [DEPTH] deep from the top and a half circle below, of half its width [r]. */
    private fun section(r: Double) = 2 * r * DEPTH + PI * r * r / 2

    @Test
    fun theRoundMovesWithItsWallsEitherWay() {
        val round = slotted.faces.single { it.surface is Cylinder }
        for (by in listOf(-0.2, 0.2, 1.0)) {
            val moved = Shells.moveFace(slotted, round.name, by).let { assertIs<Outcome.Done<Body>>(it, "by $by: $it") }.value
            // Out along the round's normal, into the slot: the slot is that much narrower all round.
            val wanted = slotted.properties.volume + (section(HALF_WIDTH) - section(HALF_WIDTH - by)) * LENGTH
            assertTrue(abs(moved.properties.volume - wanted) <= wanted * 1e-9, "by $by: ${moved.properties.volume}, $wanted")
        }
    }

    /** A convex 180° slot end pushed inward past its radius and flanks cuts back cleanly along its parallel walls. */
    @Test
    fun aConvexSlotEndPushedInPastItsRadiusCutsBackAlongItsParallelWalls() {
        val radius = 1.0
        val height = 4.0
        val push = 2.0
        val plate = Solids.box(Vec3(10.0, 10.0, height), "plate", Frame(Vec3(-5.0, -10.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val neck = Solids.box(Vec3(2.0 * radius, 2.0, height), "neck", Frame(Vec3(-radius, -1.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val end = Solids.cylinder(radius, height, "end", Frame(Vec3(0.0, 1.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val body = Booleans.union(plate, Booleans.union(neck, end).orThrow()).orThrow()
        val tip = body.faces.single { it.surface is Cylinder }
        val moved = Shells.moveFace(body, tip.name, -push).let { assertIs<Outcome.Done<Body>>(it, "$it") }.value
        val wanted = body.properties.volume - 2.0 * radius * height * push
        assertNear(wanted, checkedProperties(moved).volume, relative = 1e-6, what = "cut back past radius")
        assertNotNull(moved.faceCalled(tip.name), "the shifted slot end keeps its name")
    }
}
