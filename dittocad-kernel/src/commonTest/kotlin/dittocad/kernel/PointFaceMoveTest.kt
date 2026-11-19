package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.withLoops
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A plate whose file wrote a face of no area at a corner of its top and bottom, as a motor encoder's bracket has: a
 * plane bounded by two closed edges of no length, one a point of the top's outline and one of the bottom's. The top and
 * bottom each move as a plate's do, the face of no area staying a point on each: a closed edge on a line is a point.
 */
class PointFaceMoveTest {
    @Test
    fun topAndBottomMovePastAFaceOfNoArea() {
        val body = withPointFace(box(SIZE, SIZE, THICK))
        val found = BodyCheck.findings(body).size
        listOf(TOP, BOTTOM).forEach { face ->
            listOf(MOVE, -MOVE).forEach { by ->
                val moved = Shells.moveFace(body, face, by).orThrow()
                assertNear(SIZE * SIZE * by, checkedProperties(moved).volume - checkedProperties(body).volume, 1e-9, "$face moved $by")
                assertTrue(BodyCheck.findings(moved).size <= found, "$face moved $by: ${BodyCheck.findings(moved)}")
                assertEquals(body.faces.size, moved.faces.size, "$face moved $by keeps every face")
            }
        }
    }

    /**
     * [box] with a face of no area at its corner at the origin: a plane there across the corner, its two loops each a
     * closed edge of no length, one at the corner of the top and one at the corner of the bottom below it, each also a
     * loop's step of the top's or the bottom's outline at that corner.
     */
    private fun withPointFace(box: Body): Body {
        val corners = listOf(TOP to Vec3(0.0, 0.0, THICK), BOTTOM to Vec3.ZERO).associate { (name, at) ->
            val face = box.faces.single { it.name == name }
            val vertex = face.edges.flatMap { listOf(it.startVertex, it.endVertex) }.first { it.position.distanceTo(at) <= NEAR }
            name to Edge(Line(at, ACROSS), 0.0, 0.0, vertex, vertex)
        }
        val point = Face(
            Plane(Frame.fromZ(Vec3.ZERO, Vec3(-1.0, -1.0, 0.0).normalized())),
            true,
            corners.values.map { Loop(listOf(Coedge(it, false))) },
            FaceName("point"),
        )
        return Body(
            box.faces.map { face ->
                val edge = corners[face.name] ?: return@map face
                face.withLoops(
                    face.loops.map { loop ->
                        Loop(
                            loop.coedges.flatMap { use ->
                                if (use.endVertex === edge.startVertex) listOf(use, Coedge(edge, true)) else listOf(use)
                            },
                        )
                    },
                )
            } + point,
        )
    }

    private companion object {
        const val SIZE = 10.0
        const val THICK = 1.0
        const val MOVE = 0.05
        const val NEAR = 1e-9
        val TOP = FaceName("box.top")
        val BOTTOM = FaceName("box.bottom")
        val ACROSS = Vec3(1.0, -1.0, 0.0).normalized()
    }
}
