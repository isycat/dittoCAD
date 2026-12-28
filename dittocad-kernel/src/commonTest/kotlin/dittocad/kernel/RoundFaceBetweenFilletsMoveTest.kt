package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A narrow round rib along a shaft, its top rounded over at both ends and then filleted all round: the fillet turns the
 * ends about a middle line smaller than the move, and still runs the way it ran once the top is moved.
 */
class RoundFaceBetweenFilletsMoveTest {
    private fun ribbed(radius: Double): Body {
        val shaft = Solids.cylinder(SHAFT, 2 * LONG, "shaft", Frame.WORLD.copy(origin = Vec3(0.0, 0.0, -LONG))).orThrow()
        val round = Solids.cylinder(radius, LONG, "rib", Frame.WORLD.copy(origin = Vec3(0.0, 0.0, -LONG / 2))).orThrow()
        val slab = Solids.box(Vec3(2 * SHAFT, WIDE, 2 * LONG), "slab", Frame.WORLD.copy(origin = Vec3(0.0, -WIDE / 2, -LONG))).orThrow()
        val sharp = Booleans.union(shaft, Booleans.intersect(round, slab).orThrow()).orThrow()
        val ends = sharp.topOf(radius).edges.filter { abs(abs(it.midpoint.z) - LONG / 2) < NEAR }
        val ended = Blends.fillet(sharp, ends, END, "end").orThrow()
        return Blends.fillet(ended, ended.topOf(radius).edges.filter(::runsAlong), SIDE, "side", chain = true).orThrow()
    }

    private fun Body.topOf(radius: Double): Face =
        faces.single { face -> (face.surface as? Cylinder)?.let { abs(it.radius - radius) < NEAR && abs(it.frame.z.z) > 0.5 } == true }

    private fun runsAlong(edge: Edge): Boolean = abs(edge.midpoint.z) < NEAR

    @Test
    fun theFilletRoundItsEndsRunsTheWayItRan() {
        val body = ribbed(TOP)
        for (by in listOf(0.2, 0.5, 0.8)) {
            val moved = Shells.moveFace(body, body.topOf(TOP).name, by).orThrow()
            assertTrue(BodyCheck.findings(moved).isEmpty(), "moved $by")
            assertEquals(body.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet(), "no step, moved $by")
            assertEquals(ribbed(TOP + by).properties.volume, moved.properties.volume, 1e-6, "moved $by")
        }
    }

    private companion object {
        const val SHAFT = 13.0
        const val TOP = 15.0
        const val LONG = 16.0
        const val WIDE = 1.2
        const val END = 0.5
        const val SIDE = 0.2
        const val NEAR = 1e-6
    }
}
