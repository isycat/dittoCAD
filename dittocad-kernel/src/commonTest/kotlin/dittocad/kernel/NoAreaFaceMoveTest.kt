package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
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
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A box with a face of no area along the edge where its side meets its floor, as a file writes one where a chamfer came
 * to nothing: a plane through the edge, leaning between the two, touching the box at the edge's ends alone, each a
 * loop of one edge of no length that the faces at the box's ends hold too (cut bench motor "solid 15.face8"). The side
 * and the floor move either way, the face of no area going with their corner and keeping no area; it moved itself is
 * refused, as nothing yet grows a face from points.
 */
class NoAreaFaceMoveTest {
    @Test
    fun theFacesBesideAFaceOfNoAreaMoveEitherWay() {
        val body = boxWithNub()
        assertTrue(BodyCheck.findings(body).isEmpty(), "the box is sound: ${BodyCheck.findings(body)}")
        val volume = MassProperties.of(body).volume
        listOf(side(body), floor(body)).forEach { face ->
            listOf(BY, -BY).forEach { by ->
                val moved = Shells.moveFace(body, face, by).orThrow()
                val findings = BodyCheck.findings(moved)
                assertTrue(findings.isEmpty(), "$face moved $by, the box is sound: $findings")
                val grown = MassProperties.of(moved).volume - volume
                assertTrue(abs(grown - AREA * by) <= 1e-9, "$face moved $by grew $grown")
                val nub = moved.faces.single { it.name == NUB }
                assertTrue(
                    nub.loops.size == 2 && nub.loops.all {
                        it.coedges.single().edge.isClosed
                    },
                    "$face moved $by, the nub has no area",
                )
            }
        }
    }

    @Test
    fun aFaceOfNoAreaMovedIsRefused() {
        val refused = Shells.moveFace(boxWithNub(), NUB, -BY)
        assertTrue(refused is Outcome.Failed && "no area" in refused.failure.said.toString(), "refused: $refused")
    }

    /** The box, x -2 to 0, y 0 to 1 and z 0 to 2, with the face of no area along its edge at x 0, z 0. */
    private fun boxWithNub(): Body {
        val box = Solids.box(Vec3(WIDE, 1.0, WIDE), "b", Frame(Vec3(-WIDE, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val (side, floor) = facing(box, Vec3.X) to facing(box, -Vec3.Z)
        val edge = side.edges.single { it in floor.edges }
        val points = listOf(edge.startVertex, edge.endVertex).associateWith { Edge(Line(it.position, Vec3.Y), 0.0, 0.0, it, it) }
        val ends = listOf(facing(box, -Vec3.Y), facing(box, Vec3.Y))
        val held = ends.map { end ->
            val loop = end.loops.single()
            val at = loop.coedges.indexOfFirst { it.endVertex in points }
            val point = points.getValue(loop.coedges[at].endVertex)
            val coedges = loop.coedges.toMutableList().apply { add(at + 1, Coedge(point, true)) }
            Face(end.surface, end.forward, listOf(Loop(coedges)), end.name)
        }
        val lean = Vec3(-1.0, 0.0, -1.0) * (1.0 / sqrt(2.0))
        val nub =
            Face(Plane(Frame(edge.startVertex.position, lean, Vec3.Y)), true, points.values.map { Loop(listOf(Coedge(it, false))) }, NUB)
        return Body(box.faces - ends.toSet() + held + nub)
    }

    private fun facing(body: Body, normal: Vec3): Face = body.faces.single { it.normalAt(it.bounds.center).distanceTo(normal) < 1e-9 }

    private fun side(body: Body): FaceName = facing(body, Vec3.X).name

    private fun floor(body: Body): FaceName = facing(body, -Vec3.Z).name

    private companion object {
        const val WIDE = 2.0
        const val BY = 0.05

        /** The side's and the floor's area: each 2 by 1. */
        const val AREA = 2.0
        val NUB = FaceName("nub")
    }
}
