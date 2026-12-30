package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.CornerSinks
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SplitPoints
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.closedBand
import dittocad.kernel.topology.withLoops
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CornerReadTest {
    private val fit = Tolerance.DEFAULT

    @Test
    fun aSinkingCornerChecksOnlyFacesAtMovedVertices() {
        assertEquals(work(10), work(1000))
    }

    private fun work(count: Int): Int {
        val others = Body(
            (1..count).flatMap {
                val frame = Frame(Vec3(10.0 * it, 0.0, 0.0), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$it", frame).orThrow().faces
            },
        )
        val foot = Frame(Vec3(-3.0, -2.0, 0.0), Vec3.X, Vec3.Y)
        val bar = Solids.box(Vec3(6.0, 4.0, 10.0), "bar", foot).orThrow()
        val collar = Solids.cylinder(3.5, 2.0, "collar").orThrow()
        val body = carriedBody(others, emptyMap(), Booleans.union(bar, collar).orThrow().faces)
        val corner = body.vertices.single { it.position.distanceTo(Vec3(3.0, 2.0, 0.0)) < fit.linear }
        val spread = spread(body, corner, Vec3(2.8, 1.7, 0.0))
        var probes = 0
        val finder = CornerSinks.Finder(body.facesOf, body.facesAt, body.edgesAtEnds, fit) { edge ->
            probes++
            val a = spread.vertices.getValue(edge.startVertex)
            val b = spread.vertices.getValue(edge.endVertex)
            !edge.isClosed && ((b.position - a.position) dot (edge.endVertex.position - edge.startVertex.position)) <= 0.0
        }
        val full = assertNotNull(finder.find(body.faces))
        val all = probes
        probes = 0
        val reads = FaceReads.faces
        val faces = spread.faces(body)
        val edges = spread.edges(faces)
        val found = assertNotNull(finder.find(faces))
        assertEquals(reads, FaceReads.faces)
        assertSame(corner, found.v0)
        assertEquals(full.faces, found.faces)
        assertEquals(full.turn, found.turn)
        assertTrue(probes in 1 until all)
        assertEquals(body.edges.filter { it.startVertex === corner || it.endVertex === corner }, edges)
        return probes
    }

    @Test
    fun aSplitPointMovedByItsNeighborKeepsBothPiecesInTheSearch() {
        val box = Solids.box(Vec3(4.0, 4.0, 4.0), "bar").orThrow()
        val edge = box.edges.first()
        val mid = (edge.start + edge.end) / 2
        val middle = Vertex(edge.midpoint)
        val one = Edge(edge.curve, edge.start, mid, edge.startVertex, middle)
        val two = Edge(edge.curve, mid, edge.end, middle, edge.endVertex)
        val body = Body(
            box.faces.map { face ->
                face.withLoops(
                    face.loops.map { loop ->
                        Loop(
                            loop.coedges.flatMap { use ->
                                when {
                                    use.edge !== edge -> listOf(use)
                                    use.forward -> listOf(Coedge(one, true), Coedge(two, true))
                                    else -> listOf(Coedge(two, false), Coedge(one, false))
                                }
                            },
                        )
                    },
                )
            },
        )
        val spread = spread(body, edge.startVertex, (middle.position + edge.endVertex.position) / 2.0)
        assertTrue(spread.vertices.getValue(middle) !== middle)
        val edges = spread.edges(spread.faces(body))
        assertTrue(one in edges && two in edges)
        assertEquals(
            body.edges.filter {
                spread.vertices.getValue(it.startVertex) !== it.startVertex || spread.vertices.getValue(it.endVertex) !== it.endVertex
            },
            edges,
        )
    }

    @Test
    fun aShortBandAtRestIsStillCheckedInFaceOrder() {
        val center = Vec2(0.0, 0.0)
        val annulus = Profile(ProfileLoop.Round(center, 3.0), listOf(ProfileLoop.Round(center, 2.0, false)))
        val ring = Solids.extrude(annulus, Frame.WORLD, 4.0, "ring").orThrow()
        val bands = ring.faces.filter { face ->
            face.closedBand && face.loops.first().coedges.single().startVertex.position
                .distanceTo(face.loops.last().coedges.single().startVertex.position) == 1.0
        }
        assertEquals(2, bands.size)
        val frame = Frame(Vec3(10.0, 0.0, 0.0), Vec3.X, Vec3.Y)
        val box = Solids.box(Vec3(3.0, 3.0, 3.0), "box", frame).orThrow()
        val body = carriedBody(ring, emptyMap(), box.faces)
        val corner = box.vertices.first()
        val moved = spread(body, corner, corner.position + Vec3.X)
        val touching = body.faces.filter { it in body.facesAt.getValue(corner) }
        assertEquals(touching, moved.faces(body))
        val atLimit = spread(body, corner, corner.position + Vec3.X, fit.copy(linear = 1.0))
        assertEquals(bands + touching, atLimit.faces(body))
    }

    private fun spread(body: Body, corner: Vertex, at: Vec3, tolerance: Tolerance = fit): SplitPoints.Spread =
        SplitPoints(body.edgesAtEnds::getValue, body::facesOn, { it.surface }, tolerance)
            .spread(body.vertices.associateWith { if (it === corner) Vertex(at) else it })
}
