package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

private const val SIDE = 40.0
private const val HIGH = 10.0
private const val STEP = 4.0
private const val BORE = 6.0
private const val HOLE = 3.0

/**
 * A plate's top pushed below the floor of a counterbore in it, or pulled above the top of a boss on it (owner's report:
 * the Wabeco round plate's top pushed 5 mm into its 4 mm counterbores was refused). Only the top moves: the counterbore's
 * floor stands above it round its hole, and the boss's top lies sunk in it.
 */
class StepPassedMoveTest {
    private val top = FaceName("box.top")

    /** A plate with a round counterbore [STEP] deep and a square one, each over a hole through. */
    private fun counterbored(): Body {
        val centre = { x: Double, z: Double -> Frame.WORLD.copy(origin = Vec3(x, SIDE / 2, z)) }
        val bored = listOf(
            cylinder(BORE, STEP + 1, centre(SIDE / 4, HIGH - STEP), "bore"),
            box(2 * BORE, 2 * BORE, STEP + 1, Vec3(3 * SIDE / 4 - BORE, SIDE / 2 - BORE, HIGH - STEP), "pocket"),
            cylinder(HOLE, HIGH + 2, centre(SIDE / 4, -1.0), "hole"),
            cylinder(HOLE, HIGH + 2, centre(3 * SIDE / 4, -1.0), "slot"),
        )
        return bored.fold(box(SIDE, SIDE, HIGH)) { body, tool -> Booleans.subtract(body, tool).orThrow() }
    }

    @Test
    fun theTopPushedPastACounterboresFloorLeavesTheFloorStanding() {
        val body = counterbored()
        val steps = PI * BORE * BORE + 4 * BORE * BORE
        val holes = 2 * PI * HOLE * HOLE
        listOf(-STEP - 0.1, -5.0, -8.0).forEach { by ->
            val made = Shells.moveFace(body, top, by).orThrow()
            assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).map { it.message }, "pushed $by")
            assertEquals(body.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet(), "pushed $by, the steps' walls stay")
            // The floors, each round its hole, stay at their height; only the top round them goes down.
            val volume = (SIDE * SIDE - steps) * (HIGH + by) + (steps - holes) * (HIGH - STEP)
            assertNear(volume, MassProperties.of(made).volume, what = "the top pushed $by: its volume")
        }
        val short = Shells.moveFace(body, top, -1.0).orThrow()
        assertEquals(body.faces.map { it.name }.toSet(), short.faces.map { it.name }.toSet(), "pushed short of the floors, the steps stay")
    }

    @Test
    fun aSunkFloorPulledPastTheTopRoundItStandsAboveIt() {
        val sunk = Booleans.subtract(
            box(SIDE, SIDE, HIGH),
            box(BORE, BORE, STEP + 1, Vec3(SIDE / 4, SIDE / 4, HIGH - STEP), "sunk"),
        ).orThrow()
        listOf(STEP + 0.5, STEP + 2).forEach { by ->
            val made = Shells.moveFace(sunk, FaceName("sunk.bottom"), by).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(made).map { it.message }, "the floor pulled $by: the check")
            assertNear(
                SIDE * SIDE * HIGH + BORE * BORE * (by - STEP),
                MassProperties.of(made).volume,
                what = "the floor pulled $by: its volume",
            )
        }
    }

    @Test
    fun theTopPulledPastABossesTopLeavesItStanding() {
        val boss = Booleans.union(
            box(SIDE, SIDE, HIGH),
            cylinder(BORE, STEP, Frame.WORLD.copy(origin = Vec3(SIDE / 2, SIDE / 2, HIGH)), "boss"),
        )
            .orThrow()
        listOf(STEP + 0.5, STEP + 2).forEach { by ->
            val made = Shells.moveFace(boss, top, by).orThrow()
            assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(boss), Tolerance.DEFAULT).map { it.message }, "pulled $by")
            assertEquals(boss.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet(), "pulled $by, the boss's wall stays")
            val volume = SIDE * SIDE * (HIGH + by) - PI * BORE * BORE * (by - STEP)
            assertNear(volume, MassProperties.of(made).volume, what = "the top pulled $by: its volume")
        }
    }
}
