package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A file's solid whose edges lie off its faces: by a fraction of a micron where the bottle's band meets its wall, as
 * the system that wrote it fitted them, and by more than a micron at its foot, so that it is worked on at the model's
 * resolution. The band moved carries the wall along the loose edge, and the corner on it is held as near the faces as
 * the file held it, not to the model's resolution, which the file never met there.
 */
class LooseCarriedCornerTest {
    @Test
    fun aCornerOfALooseEdgeBetweenAMovedFaceAndOneCarriedIsMet() {
        val body = loosened(turnedBottle())
        val band = body.faces.single { it.surface is BSplineSurface }
        val found = BodyCheck.findings(body).size
        listOf(MOVE, -MOVE).forEach { by ->
            val moved = Shells.moveFace(body, band.name, by).orThrow()
            assertTrue(BodyCheck.findings(moved).size <= found, "moved $by: the checks find no more than in the file's solid")
            assertTrue((moved.properties.volume - body.properties.volume) * by > 0.0, "moved $by: the band goes")
        }
    }

    /**
     * [body] with the circle where its wall meets its band written [NEAR] wider than they meet, and the circle at its
     * foot [FAR] wider, each circle's corner on it: an edge and its corner as a file's writer may leave them.
     */
    private fun loosened(body: Body): Body {
        val wall = body.faces.single { it.surface is Cylinder }
        val band = body.faces.single { it.surface is BSplineSurface }
        val foot = body.faces.single { face -> face.surface is Plane && wall.edges.any { it in face.edges } }
        val widened = mapOf(
            wall.edges.single { it in band.edges } to NEAR,
            wall.edges.single { it in foot.edges } to FAR,
        )
        // Each widened circle's corner goes out onto it, as a writer leaves a vertex on its own edge.
        val vertices = widened.flatMap { (edge, by) ->
            val circle = edge.curve as Circle
            listOf(edge.startVertex, edge.endVertex).distinct().map { v ->
                val out = (v.position - circle.frame.origin).let { r -> r - circle.frame.z * (r dot circle.frame.z) }.normalized()
                v to Vertex(v.position + out * by)
            }
        }.toMap()
        val at = { v: Vertex -> vertices[v] ?: v }
        val edges = body.edges.associateWith { edge ->
            val curve = widened[edge]?.let { by -> (edge.curve as Circle).let { Circle(it.frame, it.radius + by) } } ?: edge.curve
            Edge(curve, edge.start, edge.end, at(edge.startVertex), at(edge.endVertex))
        }
        return Body(
            body.faces.map { face ->
                Face(
                    face.surface,
                    face.forward,
                    face.loops.map { loop ->
                        Loop(loop.coedges.map { Coedge(edges.getValue(it.edge), it.forward) })
                    },
                    face.name,
                )
            },
        )
    }

    private companion object {
        const val MOVE = 0.05

        /** How far the edge between the band and the wall lies off them: well within a micron, beyond the model's resolution. */
        const val NEAR = 3e-7

        /** How far the edge at the foot lies off its faces: past a micron, so the solid is worked on at the model's resolution. */
        const val FAR = 2e-3
    }
}
