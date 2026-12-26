package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A round boss 4 mm from a plate's edge, with a 3 mm fillet round its foot and one along that edge, in either order: the
 * ball of the second rolls off the plate's top onto the first's round and back onto the top, all along one edge. The foot
 * closes on itself, the plate's edge does not.
 *
 * The foot's round hung over the plate's rounded edge as a thin lip, whichever came first.
 */
class FootBesideARoundedEdgeTest {
    private val plate = box(60.0, 60.0, TOP, Vec3.ZERO, "plate")
    private val boss: Body = Booleans.union(plate, cylinder(10.0, 12.0, Frame.fromZ(Vec3(30.0, 14.0, TOP), Vec3.Z), "boss")).orThrow()

    private fun foot(body: Body): Edge = body.edges.single { it.isClosed && abs(it.midpoint.z - TOP) < NEAR }

    private fun edge(body: Body): Edge = body.edges.single { edge ->
        listOf(edge.startVertex, edge.endVertex).all { it.position.y < NEAR && abs(it.position.z - TOP) < NEAR }
    }

    /** [body] with [edge] rounded, smooth into all it meets, and sound; [grew] by what the rolled ball fills or takes. */
    private fun rounded(body: Body, edge: Edge, name: String, grew: Double): Body {
        val made = Blends.fillet(body, listOf(edge), RADIUS, name).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made), "$name: a sound solid")
        val over = made.faces.count { it.name.value.startsWith(name) && it.surface is Pipe }
        assertEquals(1, over, "$name: one round where the ball is on the other's")
        assertEquals(grew, made.properties.volume - body.properties.volume, CLOSE, "$name: volume")
        return made
    }

    // Both volumes by laying the ball at a grid of places over the plate, apart from the solids here.
    @Test
    fun theFootsBallRollsOntoTheRoundedEdgeAndBack() {
        val edged = Blends.fillet(boss, listOf(edge(boss)), RADIUS, "edge").orThrow()
        rounded(edged, foot(edged), "foot", FOOT_ON_THE_EDGES_ROUND)
    }

    @Test
    fun theEdgesBallRollsOntoTheFootsRoundAndBack() {
        val footed = Blends.fillet(boss, listOf(foot(boss)), RADIUS, "foot").orThrow()
        rounded(footed, edge(footed), "edge", EDGE_ON_THE_FOOTS_ROUND)
    }

    private companion object {
        const val TOP = 10.0
        const val RADIUS = 3.0
        const val NEAR = 1e-9
        const val FOOT_ON_THE_EDGES_ROUND = 124.587
        const val EDGE_ON_THE_FOOTS_ROUND = -110.536
        const val CLOSE = 2e-3
    }
}
