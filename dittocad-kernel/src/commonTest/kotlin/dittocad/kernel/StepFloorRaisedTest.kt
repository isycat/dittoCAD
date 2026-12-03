package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * A block with a step cut down from its top, the step's floor raised, by a move along its normal and by a drag of its
 * location alike. Raised flush with the top, the step's riser closes to nothing and the floor and the top are one face,
 * which answers to both their names. Raised past the top, the floor rises over the riser's end: the step is now a
 * shoulder standing up from the top, its new side facing the other way to the riser, named after the floor.
 */
class StepFloorRaisedTest {
    private fun stepped(): Body = Booleans.subtract(
        Solids.box(Vec3(WIDE, LONG, TOP), "block").orThrow(),
        Solids.box(Vec3(WIDE, LONG + 2.0, 2.0), "step", Frame(Vec3(WIDE / 2, -1.0, TOP - STEP), Vec3.X, Vec3.Y)).orThrow(),
    ).orThrow()

    private fun up(face: Face) = face.surface is Plane && face.normalAt(face.edges.first().midpoint).z > 1 - NEAR

    private fun raised(body: Body, floor: Face, by: Double): List<Pair<String, Body>> = listOf(
        "moved" to Shells.moveFace(body, floor.name, by).orThrow(),
        "dragged" to Shells.shiftFace(body, floor.name, Vec3(0.0, 0.0, by)).orThrow(),
    )

    @Test
    fun raisedFlushWithTheTopTheStepIsGone() {
        val body = stepped()
        val floor = body.faces.single { up(it) && it.bounds.center.z < TOP - NEAR }
        val top = body.faces.single { up(it) && it.bounds.center.z > TOP - NEAR }
        raised(body, floor, STEP).forEach { (how, made) ->
            assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).map { it.message }, "$how sound")
            assertEquals(6, made.faces.size, "$how: a plain block, ${made.faces.map { it.name.value }}")
            assertNear(WIDE * LONG * TOP, made.properties.volume, 1e-12, "$how:")
            listOf(floor, top).forEach { assertNotNull(made.faceNamed(it.name), "$how: the top answers to ${it.name.value}") }
        }
    }

    @Test
    fun raisedPastTheTopTheStepStandsUpFromIt() {
        val body = stepped()
        val floor = body.faces.single { up(it) && it.bounds.center.z < TOP - NEAR }
        val riser = body.faces.single {
            it.surface is Plane && it.normalAt(it.edges.first().midpoint).x > 1 - NEAR &&
                it.bounds.center.x < WIDE - NEAR
        }
        val by = STEP + RISE
        raised(body, floor, by).forEach { (how, made) ->
            assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).map { it.message }, "$how sound")
            assertNear(WIDE * LONG * TOP + WIDE / 2 * LONG * RISE, made.properties.volume, 1e-12, "$how:")
            assertEquals(8, made.faces.size, "$how: ${made.faces.map { it.name.value }}")
            val side = made.faces.single {
                it.surface is Plane && it.normalAt(it.edges.first().midpoint).x < -1 + NEAR &&
                    it.bounds.center.x > NEAR
            }
            assertEquals("${floor.name.value}~out.side3", side.name.value, "$how: the new side named after the floor")
            assertEquals(null, made.faceNamed(riser.name), "$how: the riser is gone")
        }
    }

    private companion object {
        const val WIDE = 10.0
        const val LONG = 6.0
        const val TOP = 4.0
        const val STEP = 1.0
        const val RISE = 0.5
        const val NEAR = 1e-9
    }
}
