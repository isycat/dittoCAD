package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Shells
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
 * the Wabeco round plate's top pushed 5 mm into its 4 mm counterbores was refused). The step's walls and floor are taken
 * out and the hole beneath the floor opens in the top: the plate is what it would be had it been made that thin or thick.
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

    private fun assertWhole(body: Body, volume: Double, faces: Set<String>, what: String) {
        assertEquals(emptyList(), BodyCheck.findings(body).map { it.message }, "$what: the check")
        assertNear(volume, MassProperties.of(body).volume, what = "$what: its volume")
        assertEquals(faces, body.faces.map { it.name.value }.toSet(), "$what: its faces")
    }

    @Test
    fun theTopPushedPastACounterboresFloorOpensTheHoleBeneath() {
        val body = counterbored()
        val plain = setOf("box.bottom", "box.top", "box.side0", "box.side1", "box.side2", "box.side3", "hole.side0", "slot.side0")
        listOf(-STEP - 0.1, -5.0, -8.0).forEach { by ->
            val high = HIGH + by
            val volume = SIDE * SIDE * high - 2 * PI * HOLE * HOLE * high
            assertWhole(Shells.moveFace(body, top, by).orThrow(), volume, plain, "the top pushed $by")
        }
        val short = Shells.moveFace(body, top, -1.0).orThrow()
        assertEquals(body.faces.map { it.name }.toSet(), short.faces.map { it.name }.toSet(), "pushed short of the floors, the steps stay")
    }

    @Test
    fun theTopPulledPastABossesTopTakesItIn() {
        val boss = Booleans.union(
            box(SIDE, SIDE, HIGH),
            cylinder(BORE, STEP, Frame.WORLD.copy(origin = Vec3(SIDE / 2, SIDE / 2, HIGH)), "boss"),
        )
            .orThrow()
        listOf(STEP + 0.5, STEP + 2).forEach { by ->
            val faces = setOf("box.bottom", "box.top", "box.side0", "box.side1", "box.side2", "box.side3")
            assertWhole(Shells.moveFace(boss, top, by).orThrow(), SIDE * SIDE * (HIGH + by), faces, "the top pulled $by")
        }
    }
}
