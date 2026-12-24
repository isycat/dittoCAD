package dittocad.kernel

import dittocad.kernel.boolean.withSeamsMerged
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A shaft's side a file writes in two halves, an arc of its top rim off the side by more than the model's tolerance, as a
 * fitted edge lies: the halves lie on one cylinder whatever their edges do, and are read as one face (the Wabeco's
 * graduated ring, whose 30 engraved lines each kept the end of their groove in two pieces, one drafted without the other).
 */
class LooselyHalvedWallTest {
    private val side = FaceName("shaft.side0")

    /** [body] with an arc of its top rim's radius [off] more than it is. */
    private fun loosened(body: Body, off: Double): Body {
        val arc = body.edges.first { it.curve is Circle && it.midpoint.z > TALL / 2 }
        val circle = arc.curve as Circle
        val moved = Edge(circle.copy(radius = circle.radius + off), arc.start, arc.end, arc.startVertex, arc.endVertex)
        val retraced = { loop: Loop -> Loop(loop.coedges.map { if (it.edge === arc) Coedge(moved, it.forward) else it }) }
        return Body(body.faces.map { Face(it.surface, it.forward, it.loops.map(retraced), it.name, it.origins) })
    }

    @Test
    fun halvesWithALooseRimAreOneFaceAnsweringToBothNames() {
        val halved = loosened(halvedWall(cylinder(RADIUS, TALL, name = "shaft"), side, ownNames = true), LOOSE)
        assertEquals(4, halved.faces.size)
        val read = halved.withSeamsMerged(Tolerance.DEFAULT)
        assertEquals(3, read.faces.size, "one side between two ends")
        val wall = read.faces.single { it.surface is Cylinder }
        listOf("a", "b").forEach { half -> assertEquals(wall, read.faceNamed(FaceName("${side.value}.$half")), "half $half") }
        assertNear(MassProperties.of(halved).volume, MassProperties.of(read).volume, 1e-9, "the volume:")
    }

    @Test
    fun halvesOfTwoRadiiStayApart() {
        val halved = halvedWall(cylinder(RADIUS, TALL, name = "shaft"), side, ownNames = true)
        val other = Body(
            halved.faces.map { face ->
                val wall = (face.surface as? Cylinder)?.takeIf { face.name.value.endsWith(".b") }?.copy(radius = RADIUS + LOOSE)
                Face(wall ?: face.surface, face.forward, face.loops, face.name, face.origins)
            },
        )
        assertEquals(4, other.withSeamsMerged(Tolerance.DEFAULT).faces.size)
    }

    private companion object {
        const val RADIUS = 8.0
        const val TALL = 25.0
        const val LOOSE = 1e-5
    }
}
