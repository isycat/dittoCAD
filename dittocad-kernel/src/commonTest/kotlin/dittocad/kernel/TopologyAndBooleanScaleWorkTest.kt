package dittocad.kernel

import dittocad.kernel.boolean.ManifoldWork
import dittocad.kernel.boolean.SplineWallsWork
import dittocad.kernel.boolean.separateAtSharedEdges
import dittocad.kernel.boolean.separatePinchedVertices
import dittocad.kernel.boolean.separateShellVertices
import dittocad.kernel.boolean.splineWalls
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.JoiningWork
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.EdgeChains
import dittocad.kernel.topology.EdgeChainsWork
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.WholeFacesWork
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.chained
import dittocad.kernel.topology.cutTilesIn
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val SMALL_COUNT = 10
private const val LARGE_COUNT = 1000
private const val CUBE_SIDE = 10.0
private const val DISJOINT_STEP = 20.0
private const val FAR_START = 100.0
private const val RING_RADIUS = 20.0
private const val RING_HEIGHT = 8.0

/**
 * Counted 10 vs 1,000 scale tests for topology lookups, loop chaining, edge-chain walking, manifold repair, and
 * B-spline wall overlap checks: work scales with the local scope (or linearly in pieces/edges) with identical output
 * geometry.
 */
class TopologyAndBooleanScaleWorkTest {
    private fun boxAt(origin: Vec3, prefix: String): Body =
        Solids.box(Vec3(CUBE_SIDE, CUBE_SIDE, CUBE_SIDE), prefix, Frame(origin, Vec3.X, Vec3.Y)).orThrow()

    private fun withUnrelated(base: Body, count: Int): Body {
        val extras = (0 until count).flatMap { i -> boxAt(Vec3(FAR_START + i * DISJOINT_STEP, 0.0, 0.0), "u$i").faces }
        return Body(base.faces + extras)
    }

    @Test
    fun carriedBodyFaceOfNameAndStrayQueriesReadZeroRunFacesAcrossTenAndThousandSolids() {
        fun check(count: Int) {
            val base = boxAt(Vec3.ZERO, "target")
            val whole = withUnrelated(base, count)
            val top = whole.faces.first { it.name.value == "target.top" }
            val renamed = Face(top.surface, top.forward, top.loops, FaceName("target.top"), top.origins)
            val carried = carriedBody(whole, mapOf(top to listOf(renamed)), emptyList())

            val readsBefore = FaceReads.faces
            val found = carried.faceOfName(FaceName("target.top"))
            val stray = carried.strayMost
            val loose = carried.looseness
            val reads = FaceReads.faces - readsBefore

            assertSame(renamed, found)
            assertSame(carried.faceCalled(FaceName("target.top")), found)
            assertEquals(0.0, stray)
            assertTrue(loose.isEmpty())
            assertEquals(0L, reads, "faceOfName/strayMost/looseness on carried body with $count unrelated solids read 0 RunFaces")
        }

        check(SMALL_COUNT)
        check(LARGE_COUNT)
    }

    @Test
    fun chainedLoopsAtHighDegreeHubScaleLinearlyAcrossTenAndThousandLoops() {
        fun measure(count: Int): Pair<List<Loop>, Long> {
            val hub = Vertex(Vec3.ZERO)
            val uses = ArrayList<Coedge>(count * 3)
            for (i in 0 until count) {
                val a0 = TWO_PI * (2 * i) / (2 * count)
                val a1 = TWO_PI * (2 * i + 1) / (2 * count)
                val v1 = Vertex(Vec3(cos(a0) * CUBE_SIDE, sin(a0) * CUBE_SIDE, 0.0))
                val v2 = Vertex(Vec3(cos(a1) * CUBE_SIDE, sin(a1) * CUBE_SIDE, 0.0))
                val e0 = Edge(Line(hub.position, (v1.position - hub.position).normalized()), 0.0, CUBE_SIDE, hub, v1)
                val d12 = v2.position - v1.position
                val e1 = Edge(Line(v1.position, d12.normalized()), 0.0, d12.length, v1, v2)
                val e2 = Edge(Line(v2.position, (hub.position - v2.position).normalized()), 0.0, CUBE_SIDE, v2, hub)
                uses += Coedge(e0, true)
                uses += Coedge(e1, true)
                uses += Coedge(e2, true)
            }
            val before = WholeFacesWork.chainSteps
            val loops = chained(uses)
            return loops to (WholeFacesWork.chainSteps - before)
        }

        val (smallLoops, smallSteps) = measure(SMALL_COUNT)
        val (largeLoops, largeSteps) = measure(LARGE_COUNT)

        assertEquals(SMALL_COUNT, smallLoops.size)
        assertEquals(LARGE_COUNT, largeLoops.size)
        assertTrue(smallLoops.all { it.coedges.size == 3 })
        assertTrue(largeLoops.all { it.coedges.size == 3 })
        assertTrue(largeSteps <= 4L * LARGE_COUNT, "chained hub steps scale linearly ($smallSteps -> $largeSteps)")
    }

    @Test
    fun edgeChainOnBodyStaysConstantAcrossTenAndThousandUnrelatedSolids() {
        fun measure(count: Int): Triple<List<Edge>, Long, Long> {
            val base = boxAt(Vec3.ZERO, "target")
            val whole = withUnrelated(base, count)
            val top = whole.faces.first { it.name.value == "target.top" }
            val replacement = Face(top.surface, top.forward, top.loops, top.name, top.origins)
            val carried = carriedBody(whole, mapOf(top to listOf(replacement)), emptyList())
            val start = replacement.edges.first()

            val baseTop = base.faces.first { it.name.value == "target.top" }
            val expected = EdgeChains.chainOf(base.faces, baseTop.edges.first(), baseTop)
            val visitedBefore = EdgeChainsWork.edgesVisited
            val readsBefore = FaceReads.faces
            val chain = EdgeChains.chainOf(carried, start, replacement)
            assertEquals(expected.size, chain.size)
            return Triple(chain, EdgeChainsWork.edgesVisited - visitedBefore, FaceReads.faces - readsBefore)
        }

        val (smallChain, smallVisited, smallReads) = measure(SMALL_COUNT)
        val (largeChain, largeVisited, largeReads) = measure(LARGE_COUNT)

        assertEquals(4, smallChain.size)
        assertEquals(4, largeChain.size)
        assertEquals(smallVisited, largeVisited, "EdgeChains.chainOf(body) visits same edges for 10 and 1,000 solids")
        assertEquals(0L, smallReads)
        assertEquals(0L, largeReads)
    }

    @Test
    fun manifoldPassesSkipUntouchedFacesAndShellsAcrossTenAndThousandUnrelatedSolids() {
        fun measurePinchedAndShells(count: Int): Long {
            val base = boxAt(Vec3.ZERO, "target")
            val whole = withUnrelated(base, count)
            val ordered = Body(whole.shells.flatten())
            assertSame(ordered, separateShellVertices(ordered), "disjoint shells in shell order keep exact body instance")
            val reordered = separateShellVertices(whole)
            assertEquals(ordered.faces.size, reordered.faces.size)
            for (i in ordered.faces.indices) {
                assertSame(ordered.faces[i], reordered.faces[i], "reordered disjoint shell keeps face identity")
            }
            assertSame(whole, cutTilesIn(whole), "non-spherical non-tubular body skips cutTilesIn copy")

            val touchedVertices = base.vertices.toSet()
            val before = ManifoldWork.pinchedCorners
            val result = separatePinchedVertices(whole.faces, touchedVertices::contains)
            assertSame(whole.faces, result)
            return ManifoldWork.pinchedCorners - before
        }

        val smallCorners = measurePinchedAndShells(SMALL_COUNT)
        val largeCorners = measurePinchedAndShells(LARGE_COUNT)
        assertTrue(smallCorners > 0L)
        assertEquals(smallCorners, largeCorners, "separatePinchedVertices groups only touched vertices")
    }

    @Test
    fun separateAtSharedEdgesRebuildsOnlyTouchedFacesAcrossTenAndThousandSolids() {
        fun measureSharedEdge(count: Int): Long {
            val a = boxAt(Vec3.ZERO, "a")
            val b = boxAt(Vec3(CUBE_SIDE, CUBE_SIDE, 0.0), "b")
            val sharedEdgeA = a.edges.single { edge ->
                edge.startVertex.position.x > 9.9 && edge.endVertex.position.x > 9.9 &&
                    edge.startVertex.position.y > 9.9 && edge.endVertex.position.y > 9.9
            }
            val sharedEdgeB = b.edges.single { edge ->
                edge.startVertex.position.x < 10.1 && edge.endVertex.position.x < 10.1 &&
                    edge.startVertex.position.y < 10.1 && edge.endVertex.position.y < 10.1
            }
            val flipped = sharedEdgeA.startVertex.position.distanceTo(sharedEdgeB.startVertex.position) > 1.0
            val bRewired = b.faces.map { face ->
                val loops = face.loops.map { loop ->
                    Loop(
                        loop.coedges.map { use ->
                            if (use.edge === sharedEdgeB) Coedge(sharedEdgeA, use.forward != flipped) else use
                        },
                    )
                }
                Face(face.surface, face.forward, loops, face.name, face.origins)
            }
            val extras = (0 until count).flatMap { i -> boxAt(Vec3(FAR_START + i * DISJOINT_STEP, 0.0, 0.0), "u$i").faces }
            val all = a.faces + bRewired + extras
            val before = ManifoldWork.sharedFacesRebuilt
            val separated = separateAtSharedEdges(all)
            val rebuilt = ManifoldWork.sharedFacesRebuilt - before
            for (i in (a.faces.size + bRewired.size) until all.size) {
                assertSame(all[i], separated[i], "unrelated face keeps reference identity")
            }
            return rebuilt
        }

        val smallRebuilt = measureSharedEdge(SMALL_COUNT)
        val largeRebuilt = measureSharedEdge(LARGE_COUNT)
        assertEquals(4L, smallRebuilt)
        assertEquals(smallRebuilt, largeRebuilt, "separateAtSharedEdges rebuilds only faces sharing crowded edges")
    }

    private fun ringPieces(pieces: Int): List<Face> {
        val step = TWO_PI / pieces
        val halfW = cos(step / 2.0)
        val midR = RING_RADIUS / halfW
        val bottomVerts = (0 until pieces).map { i ->
            val a = i * step
            Vertex(Vec3(RING_RADIUS * cos(a), RING_RADIUS * sin(a), 0.0))
        }
        val topVerts = bottomVerts.map { Vertex(it.position + Vec3(0.0, 0.0, RING_HEIGHT)) }
        val bottomCircle = Circle(Frame.WORLD, RING_RADIUS)
        val topCircle = Circle(Frame(Vec3(0.0, 0.0, RING_HEIGHT), Vec3.X, Vec3.Y), RING_RADIUS)
        val verticals = (0 until pieces).map { i ->
            Edge(Line(bottomVerts[i].position, Vec3.Z), 0.0, RING_HEIGHT, bottomVerts[i], topVerts[i])
        }
        return (0 until pieces).map { i ->
            val next = (i + 1) % pieces
            val a0 = i * step
            val aMid = a0 + step / 2.0
            val p0 = bottomVerts[i].position
            val p2 = bottomVerts[next].position
            val p1 = Vec3(midR * cos(aMid), midR * sin(aMid), 0.0)
            val up = Vec3(0.0, 0.0, RING_HEIGHT)
            val net = listOf(listOf(p0, p0 + up), listOf(p1, p1 + up), listOf(p2, p2 + up))
            val weights = listOf(listOf(1.0, 1.0), listOf(halfW, halfW), listOf(1.0, 1.0))
            val knotsU = listOf(i.toDouble(), i.toDouble(), i.toDouble(), (i + 1).toDouble(), (i + 1).toDouble(), (i + 1).toDouble())
            val surface = BSplineSurface(2, 1, knotsU, listOf(0.0, 0.0, RING_HEIGHT, RING_HEIGHT), net, weights)
            val botArc = Edge(bottomCircle, a0, a0 + step, bottomVerts[i], bottomVerts[next])
            val topArc = Edge(topCircle, a0, a0 + step, topVerts[i], topVerts[next])
            val loop = Loop(
                listOf(
                    Coedge(botArc, true),
                    Coedge(verticals[next], true),
                    Coedge(topArc, false),
                    Coedge(verticals[i], false),
                ),
            )
            Face(surface, true, listOf(loop), FaceName("strip$i"))
        }
    }

    @Test
    fun splineWallsPruneNonOverlappingPiecesAndReuseFirstJoin() {
        val smallFaces = ringPieces(8)
        val largeFaces = ringPieces(32)

        val laidBefore = JoiningWork.laid
        val checksBeforeSmall = SplineWallsWork.overlapChecks
        val smallWall = splineWalls(smallFaces, Tolerance.DEFAULT)
        val smallChecks = SplineWallsWork.overlapChecks - checksBeforeSmall
        val smallLaid = JoiningWork.laid - laidBefore

        val checksBeforeLarge = SplineWallsWork.overlapChecks
        val largeWall = splineWalls(largeFaces, Tolerance.DEFAULT)
        val largeChecks = SplineWallsWork.overlapChecks - checksBeforeLarge

        assertEquals(1, smallWall.walls.size)
        assertEquals(1, largeWall.walls.size)
        assertTrue(smallLaid < 8L * 4L, "reuses first pair join ($smallLaid)")
        val quadraticFull = 32L * 31L * 9L
        assertTrue(
            largeChecks * 4L < quadraticFull,
            "BoxTree prunes distant spline wall pieces ($smallChecks for 8, $largeChecks for 32 vs $quadraticFull quadratic)",
        )
    }
}
