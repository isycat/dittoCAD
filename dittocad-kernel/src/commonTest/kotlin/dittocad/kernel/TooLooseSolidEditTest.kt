package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Faces deleted and moved on a solid a file wrote too loosely to be worked on at its own accuracy, an edge of it
 * further than [LOOSEST_FIT] off its face: what the file left loose is not the edit's fault, and stops none (owner
 * regression case 425: no face of a solid of the reference STEP file could be deleted, a vertex of it lying a third of a micron off
 * its edge).
 */
class TooLooseSolidEditTest {
    private val plate = box(60.0, 40.0, 10.0, name = "plate")
    private val plateFaces = plate.faces.map { it.name }.toSet()

    /** [body] with each edge [placed] gives another for put in its place, in every face that runs it. */
    private fun replaced(body: Body, placed: (Edge) -> Edge?): Body {
        val made = body.edges.mapNotNull { edge -> placed(edge)?.let { edge to it } }.toMap()
        return Body(
            body.faces.map { face ->
                val placing = { use: Coedge -> made[use.edge]?.let { Coedge(it, use.forward) } ?: use }
                val loops = face.loops.map { loop -> Loop(loop.coedges.map(placing)) }
                if (face.edges.none(made::containsKey)) face else Face(face.surface, face.forward, loops, face.name, face.origins)
            },
        )
    }

    /** [body] with its straight edge through [on] and along [way] lying [by] off where it lay: further off its faces than a file may be. */
    private fun withAnEdgeOff(body: Body, on: Vec3, way: Vec3, by: Vec3): Body = replaced(body) { edge ->
        val line = (edge.curve as? Line)?.takeIf { it.direction.distanceTo(way) <= 1e-9 || it.direction.distanceTo(-way) <= 1e-9 }
        line?.takeIf { (on - it.origin).let { to -> (to - it.direction * (to dot it.direction)).length } <= 1e-9 }
            ?.let { Edge(Line(it.origin + by, it.direction), edge.start, edge.end, edge.startVertex, edge.endVertex) }
    }

    /** [body] with its vertex [at] standing [by] off where it stood, every edge that ends there ending as far off it. */
    private fun withAVertexOff(body: Body, at: Vec3, by: Vec3): Body {
        val stood = body.vertices.single { it.position.distanceTo(at) <= 1e-9 }
        val stands = Vertex(at + by)
        return replaced(body) { edge ->
            val ends = listOf(edge.startVertex, edge.endVertex).map { if (it === stood) stands else it }
            Edge(edge.curve, edge.start, edge.end, ends[0], ends[1]).takeIf { edge.startVertex === stood || edge.endVertex === stood }
        }
    }

    private fun assertTooLoose(body: Body) {
        assertEquals(Tolerance.DEFAULT, Tolerance.DEFAULT.over(body), "a solid too loose to be worked on at its own accuracy")
        assertTrue(BodyCheck.findings(body, Tolerance.DEFAULT).isNotEmpty(), "the check finds what the file left loose")
    }

    @Test
    fun aHoleInASolidTooLooseToBeRightIsFilled() {
        val drilled = Booleans.subtract(plate, cylinder(6.0, 20.0, Frame.WORLD.copy(origin = Vec3(30.0, 20.0, 4.0)), "hole")).orThrow()
        val loose = withAnEdgeOff(drilled, Vec3(0.0, 0.0, 0.0), Vec3.Y, Vec3.X * (2 * LOOSEST_FIT))
        assertTooLoose(loose)
        val hole = loose.faces.filter { it.name.value.startsWith("hole") }.map { it.name }.toSet()
        val healed = Heals.deleteFaces(loose, hole).orThrow()
        assertEquals(plateFaces, healed.faces.map { it.name }.toSet())
        assertTrue(BodyCheck.newFindings(healed, listOf(loose), Tolerance.DEFAULT).isEmpty(), "nothing wrong the file did not leave")
        assertNear(loose.properties.volume + PI * 36.0 * 6.0, healed.properties.volume, 1e-9, "the hole filled")
    }

    /**
     * A face moved on such a solid carries the edges below it on to its new corners, though the vertex one of them
     * starts from stands a third of a micron off where its faces meet: the edge ends there as loosely as the file left it.
     */
    @Test
    fun aFaceMovesOnASolidWhoseVertexStandsOffItsEdges() {
        val far = withAnEdgeOff(plate, Vec3(60.0, 40.0, 0.0), Vec3.X, Vec3.Y * (2 * LOOSEST_FIT))
        val loose = withAVertexOff(far, Vec3.ZERO, Vec3.X * 3e-4)
        assertTooLoose(loose)
        val raised = Shells.moveFace(loose, FaceName("plate.top"), 5.0).orThrow()
        assertTrue(BodyCheck.newFindings(raised, listOf(loose), Tolerance.DEFAULT).isEmpty(), "nothing wrong the file did not leave")
        assertNear(loose.properties.volume + 60.0 * 40.0 * 5.0, raised.properties.volume, 1e-6, "the top five higher")
        val bottom = { body: Body -> body.faces.single { it.name == FaceName("plate.bottom") } }
        assertTrue(bottom(raised) === bottom(loose), "the bottom, which the move leaves where it was, kept as the file wrote it")
    }

    /**
     * An edge an edit carried whole, as a file's edge carried with the face it bounds, that lies off its faces as far as
     * it did before, under a micron, and misses its corners, placed anew on the moved surfaces, by as much: the file's
     * looseness carried, not the edit's fault. The same edge further off, or not carried, is the edit's.
     */
    @Test
    fun anEdgeCarriedWholeMissesItsCornersAsLooselyAsItWas() {
        val off = 8e-7
        val loose = withAnEdgeOff(plate, Vec3(0.0, 0.0, 10.0), Vec3.X, Vec3.Z * off)
        val carried = loose.edges.single { edge -> edge.endGap > off / 2 }
        assertTrue(BodyCheck.findings(loose, Tolerance.DEFAULT).isNotEmpty(), "the edge misses its corners")
        val found = { by: Double? ->
            BodyCheck.newFindings(loose, listOf(plate), Tolerance.DEFAULT, carried = listOfNotNull(by?.let { carried to it }).toMap())
        }
        assertTrue(found(off).isEmpty(), "carried as loose")
        assertTrue(found(off / 4).isNotEmpty(), "further off than it was")
        assertTrue(found(null).isNotEmpty(), "not carried")
    }
}
