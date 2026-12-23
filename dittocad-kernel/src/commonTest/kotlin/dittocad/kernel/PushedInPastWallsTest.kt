package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val TOP = 20.0
private const val PLATE = 10.0
private const val LEDGE = 17.0

/**
 * Report 166 (the Wabeco round plate's top pushed in): a round plate on a narrower leg, slots through it counterbored
 * from the top. Its top pushed in past the counterbores' floors, and on past where the plate's rim ends into the leg,
 * is the body cut there but for the floors, which stand as they were on what lies under them. Nothing is refused until
 * the top goes right through, which is said so.
 */
class PushedInPastWallsTest {
    private val body: Body = run {
        val plate = Solids.cylinder(40.0, TOP - PLATE, "plate", Frame.WORLD.copy(origin = Vec3(0.0, 0.0, PLATE))).orThrow()
        val leg = Solids.cylinder(20.0, PLATE + 1.0, "leg", Frame.WORLD).orThrow()
        listOf(1.0, -1.0).foldIndexed(Booleans.union(plate, leg).orThrow()) { index, made, side ->
            val narrow = Solids.box(
                Vec3(12.0, 4.0, TOP),
                "slot$index",
                Frame.WORLD.copy(origin = Vec3(side * 24.0 - 6.0, -2.0, PLATE - 1.0)),
            )
            val wide = Solids.box(Vec3(16.0, 8.0, TOP), "bore$index", Frame.WORLD.copy(origin = Vec3(side * 24.0 - 8.0, -4.0, LEDGE)))
            Booleans.subtract(Booleans.subtract(made, narrow.orThrow()).orThrow(), wide.orThrow()).orThrow()
        }
    }

    private val top = body.faces.single { face ->
        face.surface is Plane && face.edges.all { abs(it.midpoint.z - TOP) < 1e-9 }
    }.name

    /** [body] less everything above [high] but what lies under the counterbores. */
    private fun cutAt(high: Double): Body {
        val above = Solids.box(Vec3(200.0, 200.0, 100.0), "cut", Frame.WORLD.copy(origin = Vec3(-100.0, -100.0, high))).orThrow()
        val cut = listOf(1.0, -1.0).fold(above) { made, side ->
            val under = Solids.box(Vec3(16.0, 8.0, 200.0), "under$side", Frame.WORLD.copy(origin = Vec3(side * 24.0 - 8.0, -4.0, -50.0)))
            Booleans.subtract(made, under.orThrow()).orThrow()
        }
        return Booleans.subtract(body, cut).orThrow()
    }

    @Test
    fun theTopPushedInPastWhereItsWallsEndIsTheBodyCutThere() {
        // Before the counterbores' floors, past them, and past where the plate's rim ends into the leg.
        listOf(2.0, 5.0, 12.0, 19.0).forEach { by ->
            val moved = Shells.moveFace(body, top, -by).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "pushed in $by: the check")
            assertNear(cutAt(TOP - by).properties.volume, moved.properties.volume, 1e-9, "pushed in $by, beside the body cut there:")
        }
    }

    @Test
    fun theTopPushedRightThroughSaysSo() {
        val refused = assertIs<Outcome.Failed>(Shells.moveFace(body, top, -25.0))
        assertTrue("right through" in refused.failure.message, refused.failure.message)
    }
}
