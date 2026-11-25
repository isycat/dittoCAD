package dittocad.kernel

import dittocad.kernel.construct.looseCarried
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * An edge a file writes a hair off its faces, within the resolution, and carried by a move, stays as loose as it lay:
 * carried with faces each fitted within the resolution, it may end a hair past it, and the check holds it to what it
 * was, not to the resolution alone (the Voron toolhead's edges of face 425 by face 439, refused at ±0.01 mm without it).
 */
class LooseCarriedWithinTest {
    @Test
    fun anEdgeWithinTheResolutionOffItsFacesIsCarriedAsLooseAsItLay() {
        val body = widened(turnedBottle())
        val wall = body.faces.single { it.surface is Cylinder }
        val band = body.faces.single { it.surface is BSplineSurface }
        val edge = wall.edges.single { it in band.edges }
        val carried = body.edges.associateWith { Edge(it.curve, it.start, it.end, it.startVertex, it.endVertex) }
        val loose = looseCarried(body, carried)
        val by = assertNotNull(loose[carried.getValue(edge)], "the edge carried is held as loosely as it lay")
        assertEquals(NEAR, by, NEAR * ROUNDING, "as loose as it lay")
    }

    /** [body] with the circle where its wall meets its band written [NEAR] wider than they meet, its corner on it. */
    private fun widened(body: Body): Body {
        val wall = body.faces.single { it.surface is Cylinder }
        val band = body.faces.single { it.surface is BSplineSurface }
        val edge = wall.edges.single { it in band.edges }
        val circle = edge.curve as Circle
        val vertices = listOf(edge.startVertex, edge.endVertex).distinct().associateWith { v ->
            val out = (v.position - circle.frame.origin).let { r -> r - circle.frame.z * (r dot circle.frame.z) }.normalized()
            Vertex(v.position + out * NEAR)
        }
        val at = { v: Vertex -> vertices[v] ?: v }
        val edges = body.edges.associateWith { e ->
            val curve = if (e === edge) Circle(circle.frame, circle.radius + NEAR) else e.curve
            Edge(curve, e.start, e.end, at(e.startVertex), at(e.endVertex))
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
        /** How far the edge lies off its faces: within the model's resolution. */
        const val NEAR = 5e-8

        /** How near the stray found is to the one written: the gauge's rounding. */
        const val ROUNDING = 1e-2
    }
}
