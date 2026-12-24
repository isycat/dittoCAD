package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A shaft's side a file writes in two halves, an arc of its top rim off the side by more than the model's tolerance, so
 * opening the file leaves the halves apart: drafting either half drafts the whole side, not one half beside a step.
 */
class DraftHalvedWallTest {
    private val side = FaceName("shaft.side0")

    /** [body] with an arc of its top rim's radius [LOOSE] more than it is. */
    private fun loosened(body: Body): Body {
        val arc = body.edges.first { it.curve is Circle && it.midpoint.z > TALL / 2 }
        val circle = arc.curve as Circle
        val moved = Edge(circle.copy(radius = circle.radius + LOOSE), arc.start, arc.end, arc.startVertex, arc.endVertex)
        val retraced = { loop: Loop -> Loop(loop.coedges.map { if (it.edge === arc) Coedge(moved, it.forward) else it }) }
        return Body(body.faces.map { Face(it.surface, it.forward, it.loops.map(retraced), it.name, it.origins) })
    }

    @Test
    fun eitherHalfDraftsTheWholeWall() {
        val halved = loosened(halvedWall(cylinder(RADIUS, TALL, name = "shaft"), side, ownNames = true))
        val top = RADIUS - TALL * tan(ANGLE)
        val cone = PI * TALL * (RADIUS * RADIUS + RADIUS * top + top * top) / 3
        listOf("a", "b").forEach { half ->
            val made = Shells.draft(halved, setOf(FaceName("${side.value}.$half")), ANGLE, Frame.WORLD).orFail()
            assertEquals(3, made.faces.size, "one side between two ends")
            assertNear(cone, MassProperties.of(made).volume, 1e-2, "the volume, half $half:")
            assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(halved), Tolerance.DEFAULT))
        }
    }

    @Test
    fun aDraftByNothingLeavesTheHalves() {
        val halved = loosened(halvedWall(cylinder(RADIUS, TALL, name = "shaft"), side, ownNames = true))
        assertEquals(halved, Shells.draft(halved, setOf(FaceName("${side.value}.a")), 0.0, Frame.WORLD).orFail())
    }

    private companion object {
        const val RADIUS = 8.0
        const val TALL = 25.0
        const val LOOSE = 1e-5
        const val ANGLE = 3 * PI / 180
    }
}
