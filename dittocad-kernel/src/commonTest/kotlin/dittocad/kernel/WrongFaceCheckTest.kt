package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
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
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Solids that are wrong though every edge of theirs is used once each way, lies on its faces and closes its loops: the
 * check finds them by what their faces bound. A corner blend returned one, its volume 2% short, that only a test of
 * its reflection caught (a prism over a parallelogram, its top front edge filleted, then the three edges at a corner).
 */
class WrongFaceCheckTest {
    /** [body] with each edge [swapped] names in place of the one it names, in every loop that uses it. */
    private fun Body.with(swapped: Map<Edge, Edge>) = Body(
        faces.map { face ->
            Face(
                face.surface,
                face.forward,
                face.loops.map { loop -> Loop(loop.coedges.map { Coedge(swapped[it.edge] ?: it.edge, it.forward) }) },
                face.name,
            )
        },
    )

    /**
     * A box with one edge filleted, and the same with the fillet's two arcs run the long way round between the same
     * ends: the fillet's boundary then goes once round its cylinder and bounds, not a quarter of it, but the three
     * quarters left less the whole.
     */
    @Test
    fun aFaceWhoseArcsRunTheLongWayRoundIsFound() {
        val box = Solids.box(Vec3(30.0, 20.0, 10.0), "b").orThrow()
        val rounded = Blends.fillet(box, Blends.edgesBetween(box, FaceName("b.top"), FaceName("b.side0")), 4.0, "f").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(rounded), "the filleted box")
        val fillet = rounded.faces.single { it.surface is Cylinder }
        val arcs = fillet.edges.filter { it.curve is Circle }
        assertEquals(2, arcs.size, "the fillet's arcs")
        val wrong = rounded.with(
            arcs.associateWith { arc ->
                val turn = if (arc.end > arc.start) -2 * PI else 2 * PI
                Edge(arc.curve, arc.start, arc.end + turn, arc.startVertex, arc.endVertex)
            },
        )
        val findings = BodyCheck.findings(wrong)
        assertTrue(findings.any { fillet.name in it.faces && "bounds no area" in it.message }, "the fillet is found: $findings")
    }

    /**
     * A block with a hole down through it that lies wholly outside the block: its top and bottom keep the hole's rims
     * as loops, clear of their outlines, and its wall stands beside it. So a chamfer came out, pulled on until its rim
     * had passed a pocket cut into it altogether (regression case 381): no two edges cross, every face bounds area, and
     * each face with such a hole is found.
     */
    @Test
    fun aHoleLeftOutsideItsFacesOutlineIsFound() {
        val hole = cylinder(2.0, 30.0, Frame.WORLD.copy(origin = Vec3(30.0, 5.0, -10.0)))
        val plate = Booleans.subtract(box(40.0, 10.0, 10.0), hole).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(plate), "the plate with its hole")
        val block = box(20.0, 10.0, 10.0)
        val faces = { up: Double -> { face: Face -> face.surface is Plane && face.normalAt(face.edges.first().midpoint).z * up > LEVEL } }
        val flat = { body: Body, up: Double -> body.faces.single(faces(up)) }
        val rim = { face: Face -> face.loops.single { loop -> loop.coedges.any { it.edge.curve is Circle } } }
        val holed = listOf(1.0, -1.0).associate { up -> flat(block, up) to rim(flat(plate, up)) }
        val wrong = Body(
            block.faces.map { face -> holed[face]?.let { Face(face.surface, face.forward, face.loops + it, face.name) } ?: face } +
                plate.faces.single { it.surface is Cylinder },
        )
        val findings = BodyCheck.findings(wrong)
        holed.keys.forEach { face ->
            val found = findings.any { face.name in it.faces && "lies outside what the rest of its boundary bounds" in it.message }
            assertTrue(found, "the hole of ${face.name} is found: $findings")
        }
    }

    /**
     * A block's top with a hole whose two corners lie on the top's edge and whose rim bulges out across it between them:
     * so a bore's rim stayed whole in a wall on the door stop once a fillet above it had rolled back down to its rail,
     * the rim rising 0.15 mm past it. Every corner of the hole lies on the outline, which says nothing of which side the
     * hole is on: its edges' middles, one inside and one out, find it.
     */
    @Test
    fun aHoleBulgingAcrossItsOutlineBetweenCornersOnItIsFound() {
        val block = box(20.0, 10.0, 10.0)
        val top = block.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > LEVEL }
        val rim = Circle(Frame(Vec3(10.0, 9.0, 10.0), Vec3.X, Vec3.Y), 2.0)
        val (east, west) = Vertex(rim.point(PI / 6)) to Vertex(rim.point(5 * PI / 6))
        val bulge = Edge(rim, PI / 6, 5 * PI / 6, east, west)
        val inside = Edge(rim, 5 * PI / 6, 2 * PI + PI / 6, west, east)
        val holed = Face(top.surface, top.forward, top.loops + Loop(listOf(Coedge(inside, false), Coedge(bulge, false))), top.name)
        val findings = BodyCheck.findings(Body(block.faces.map { if (it === top) holed else it }))
        assertTrue(findings.any { top.name in it.faces && "crosses another of its loops" in it.message }, "the hole is found: $findings")
    }

    /**
     * A block's top with a single-edge closed circular hole whose seam corner and opposite midpoint both lie inside the
     * outline while the top of the circle bulges past the outline's edge (and the same bulging past a slanted edge so
     * all four cardinal points also lie inside): exact [dittocad.kernel.geometry.Curve.outermost] points find both,
     * while a hole wholly inside passes clean.
     */
    @Test
    fun aSingleEdgeCircularHoleBulgingAcrossItsOutlineIsFound() {
        val block = box(10.0, 10.0, 10.0)
        val top = block.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > LEVEL }
        fun withHole(center: Vec3, radius: Double, on: Face): Body {
            val rim = Circle(Frame(center, Vec3.X, Vec3.Y), radius)
            val seam = Vertex(rim.point(0.0))
            val edge = Edge(rim, 0.0, 2 * PI, seam, seam)
            val holed = Face(on.surface, on.forward, on.loops + Loop(listOf(Coedge(edge, false))), on.name)
            return Body(listOf(holed))
        }
        val inside = withHole(Vec3(5.0, 5.0, 10.0), 2.0, top)
        assertEquals(emptyList(), BodyCheck.findings(inside).filter { "crosses another of its loops" in it.message }, "valid hole inside")
        // Seam (7.0, 8.5) and midpoint (3.0, 8.5) both lie inside [0, 10] x [0, 10], while top (5.0, 10.5) sticks out.
        val axisBulge = BodyCheck.findings(withHole(Vec3(5.0, 8.5, 10.0), 2.0, top))
        assertTrue(axisBulge.any { top.name in it.faces && "crosses another of its loops" in it.message }, "axis bulge: $axisBulge")
        // Chamfered corner x + y <= 10: all four cardinal points of circle at (3.8, 3.8) r=2 lie inside (<= 9.6),
        // while the 45-degree extreme (5.214, 5.214) sticks past x + y = 10.
        val corners = listOf(Vec3(0.0, 0.0, 0.0), Vec3(10.0, 0.0, 0.0), Vec3(0.0, 10.0, 0.0)).map(::Vertex)
        val triEdges = corners.indices.map { i ->
            val (a, b) = corners[i] to corners[(i + 1) % corners.size]
            (b.position - a.position).let { Edge(Line(a.position, it.normalized()), 0.0, it.length, a, b) }
        }
        val tri = Face(Plane(Frame.WORLD), true, listOf(Loop(triEdges.map { Coedge(it, true) })), FaceName("tri"))
        val diagBulge = BodyCheck.findings(withHole(Vec3(3.8, 3.8, 0.0), 2.0, tri))
        assertTrue(diagBulge.any { tri.name in it.faces && "crosses another of its loops" in it.message }, "diagonal bulge: $diagBulge")
    }

    /**
     * A face on a B-spline surface, whose area is read in the surface's parameters: its boundary the right way round
     * bounds it, and the same edges the other way round bound nothing.
     */
    @Test
    fun aBSplineFaceWhoseBoundaryRunsTheWrongWayIsFound() {
        val corners = listOf(Vec3(0.0, 0.0, 0.0), Vec3(4.0, 0.0, 0.0), Vec3(4.0, 3.0, 0.8), Vec3(0.0, 3.0, 0.0))
        val twisted = BSplineSurface(1, 1, STRAIGHT, STRAIGHT, listOf(listOf(corners[0], corners[3]), listOf(corners[1], corners[2])))
        val vertices = corners.map(::Vertex)
        val edges = vertices.indices.map { i ->
            val (from, to) = vertices[i] to vertices[(i + 1) % vertices.size]
            (to.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to) }
        }
        val round = Loop(edges.map { Coedge(it, true) })
        val back = Loop(edges.asReversed().map { Coedge(it, false) })
        val found = { loop: Loop ->
            BodyCheck.findings(Body(listOf(Face(twisted, true, listOf(loop), FaceName("patch"))))).filter { "bounds no area" in it.message }
        }
        assertEquals(emptyList(), found(round), "the patch as it is")
        assertEquals(1, found(back).size, "the patch with its boundary the wrong way round")
    }

    private companion object {
        val STRAIGHT = listOf(0.0, 0.0, 1.0, 1.0)

        // How far along z the normal of a face that lies level points, at least.
        const val LEVEL = 0.5
    }
}
