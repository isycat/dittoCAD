package dittocad.kernel

import dittocad.kernel.boolean.AbuttingWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.facesMeasured
import dittocad.kernel.construct.BoreWork
import dittocad.kernel.construct.Bores
import dittocad.kernel.construct.MoveRangeWork
import dittocad.kernel.construct.ReimprintWork
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.reimprinted
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.EdgesNearEditWork
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.laidBeside
import dittocad.kernel.topology.startOfMoving
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val SMALL_COUNT = 10
private const val LARGE_COUNT = 1000
private const val CUBE_SIDE = 10.0
private const val DISJOINT_STEP = 20.0
private const val FAR_START = 100.0
private const val VOLUME_TOL = 1e-6
private const val RANGE_TOL = 1e-5
private const val STRAY_OFF = 1e-5

/**
 * Counted 10 vs 1,000 scale tests for abutting solid detection, reimprint & carried face moves, bore shifts,
 * move range turn searches, and local edge laying near an edit: work scales with the local touched scope (or
 * O(N log N) for N abutting solids) while producing identical volumes, face counts, and edge counts.
 */
class BooleanAndMoveScaleWorkTest {
    private fun boxAt(origin: Vec3, size: Vec3, prefix: String): Body = Solids.box(size, prefix, Frame(origin, Vec3.X, Vec3.Y)).orThrow()

    private fun unrelatedBoxes(count: Int, zOffset: Double = 0.0): List<Body> = (0 until count).map { i ->
        boxAt(Vec3(FAR_START + i * DISJOINT_STEP, 0.0, zOffset), Vec3(CUBE_SIDE, CUBE_SIDE, CUBE_SIDE), "u$i")
    }

    private fun withUnrelated(base: Body, count: Int, zOffset: Double = 0.0): Body =
        Body(base.faces + unrelatedBoxes(count, zOffset).flatMap { it.faces })

    @Test
    fun abuttingSolidsScaleLinearlyInOverlappingPairsAcrossTenAndThousandSolids() {
        fun measureRow(count: Int): Triple<Body, Long, Long> {
            val row = (0 until count).map { i ->
                boxAt(Vec3(i * CUBE_SIDE, 0.0, 0.0), Vec3(CUBE_SIDE, CUBE_SIDE, CUBE_SIDE), "r$i")
            }
            val runsBefore = Booleans.runs
            val pairsBefore = AbuttingWork.pairs
            val edgesBefore = AbuttingWork.edgeChecks
            val made = assertNotNull(Booleans.abutted(row))
            assertEquals(runsBefore, Booleans.runs, "abutting row runs zero Booleans")
            return Triple(made, AbuttingWork.pairs - pairsBefore, AbuttingWork.edgeChecks - edgesBefore)
        }

        val (small, smallPairs, smallEdges) = measureRow(SMALL_COUNT)
        val (large, largePairs, largeEdges) = measureRow(LARGE_COUNT)

        assertEquals(SMALL_COUNT - 1L, smallPairs, "10 abutting boxes check only adjacent pairs")
        assertEquals(LARGE_COUNT - 1L, largePairs, "1,000 abutting boxes check only adjacent pairs, not O(N^2)")
        assertTrue(largeEdges * SMALL_COUNT <= smallEdges * LARGE_COUNT * 2L, "edge checks scale linearly ($smallEdges -> $largeEdges)")
        assertEquals(SMALL_COUNT * CUBE_SIDE * CUBE_SIDE * CUBE_SIDE, MassProperties.of(small).volume, VOLUME_TOL)
        assertEquals(LARGE_COUNT * CUBE_SIDE * CUBE_SIDE * CUBE_SIDE, MassProperties.of(large).volume, VOLUME_TOL)
        assertEquals(6, small.faces.size)
        assertEquals(6, large.faces.size)
        assertEquals(12, small.edges.size)
        assertEquals(12, large.edges.size)
        assertEquals(emptyList(), BodyCheck.findings(small))
        assertEquals(emptyList(), BodyCheck.findings(large))

        fun measureDisjoint(count: Int): Pair<Body, Long> {
            val boxes = unrelatedBoxes(count)
            val pairsBefore = AbuttingWork.pairs
            val made = assertNotNull(Booleans.abutted(boxes))
            return made to (AbuttingWork.pairs - pairsBefore)
        }

        val (disjointSmall, disjointSmallPairs) = measureDisjoint(SMALL_COUNT)
        val (disjointLarge, disjointLargePairs) = measureDisjoint(LARGE_COUNT)
        assertEquals(0L, disjointSmallPairs, "10 disjoint boxes check 0 pairs")
        assertEquals(0L, disjointLargePairs, "1,000 disjoint boxes check 0 pairs")
        assertEquals(6 * SMALL_COUNT, disjointSmall.faces.size)
        assertEquals(6 * LARGE_COUNT, disjointLarge.faces.size)
        assertEquals(12 * SMALL_COUNT, disjointSmall.edges.size)
        assertEquals(12 * LARGE_COUNT, disjointLarge.edges.size)
    }

    @Test
    fun reimprintMeasuresOnlyLocalClusterAcrossTenAndThousandUnrelatedSolids() {
        data class Run(
            val volumeDelta: Double,
            val faceDelta: Int,
            val edgeDelta: Int,
            val measured: Long,
            val sheetPairs: Long,
            val rimPointChecks: Long,
            val closePoints: Long,
            val stopPoints: Long,
        )

        fun runWith(count: Int): Run {
            val freshBase = boxAt(Vec3.ZERO, Vec3(20.0, 20.0, 10.0), "base")
            val freshBoss = boxAt(Vec3(0.0, 0.0, 10.0), Vec3(10.0, 20.0, 5.0), "boss")
            val freshStepped = Booleans.union(freshBase, freshBoss).orThrow()
            val body = withUnrelated(freshStepped, count)
            val shelf = body.faces.single { face ->
                face.surface is Plane && face.bounds.minZ > 9.9 && face.bounds.maxZ < 10.1 && face.bounds.maxX < 25.0
            }
            val measuredBefore = facesMeasured
            val pairsBefore = ReimprintWork.sheetPairs
            val rimBefore = ReimprintWork.rimPointChecks
            val closeBefore = ReimprintWork.closePoints
            val stopBefore = ReimprintWork.stopPoints
            val made = assertNotNull(reimprinted(body, shelf, Vec3(0.0, 0.0, 2.0), Tolerance.DEFAULT))
            assertTrue(BodyCheck.soundSince(made, listOf(body), Tolerance.DEFAULT))
            val delta = MassProperties.taken(made, body, shelf.bounds)
            return Run(
                volumeDelta = delta,
                faceDelta = made.faces.size - body.faces.size,
                edgeDelta = made.edges.size - body.edges.size,
                measured = facesMeasured - measuredBefore,
                sheetPairs = ReimprintWork.sheetPairs - pairsBefore,
                rimPointChecks = ReimprintWork.rimPointChecks - rimBefore,
                closePoints = ReimprintWork.closePoints - closeBefore,
                stopPoints = ReimprintWork.stopPoints - stopBefore,
            )
        }

        val small = runWith(SMALL_COUNT)
        val large = runWith(LARGE_COUNT)

        assertEquals(small.volumeDelta, large.volumeDelta, VOLUME_TOL)
        assertTrue(small.volumeDelta > 0.0, "pulling shelf outward increases volume")
        assertEquals(small.faceDelta, large.faceDelta)
        assertEquals(small.edgeDelta, large.edgeDelta)
        assertEquals(small.measured, large.measured, "reimprint measures only local faces, not 1,000 unrelated solids")
        assertEquals(small.sheetPairs, large.sheetPairs)
        assertEquals(small.rimPointChecks, large.rimPointChecks)
        assertEquals(small.closePoints, large.closePoints)
        assertEquals(small.stopPoints, large.stopPoints)
    }

    @Test
    fun boreShiftStaysLocalAcrossTenAndThousandUnrelatedSolids() {
        val plate = boxAt(Vec3.ZERO, Vec3(30.0, 30.0, 10.0), "plate")
        val drill = Solids.cylinder(3.0, 14.0, "hole", Frame(Vec3(15.0, 15.0, -2.0), Vec3.X, Vec3.Y)).orThrow()
        val drilled = Booleans.subtract(plate, drill).orThrow()

        data class Run(val volumeDelta: Double, val faceDelta: Int, val edgeDelta: Int, val wallsScanned: Long, val facesChecked: Long)

        fun runWith(count: Int): Run {
            val body = withUnrelated(drilled, count)
            val wall = body.faces.first { it.surface is Cylinder }
            val wallsBefore = BoreWork.wallsScanned
            val facesBefore = BoreWork.facesChecked
            val made = assertNotNull(Bores.shifted(body, wall, Vec3(2.0, 0.0, 0.0), Tolerance.DEFAULT))
            assertTrue(BodyCheck.soundSince(made, listOf(body), Tolerance.DEFAULT))
            val delta = MassProperties.taken(made, body, plate.bounds)
            return Run(
                volumeDelta = delta,
                faceDelta = made.faces.size - body.faces.size,
                edgeDelta = made.edges.size - body.edges.size,
                wallsScanned = BoreWork.wallsScanned - wallsBefore,
                facesChecked = BoreWork.facesChecked - facesBefore,
            )
        }

        val small = runWith(SMALL_COUNT)
        val large = runWith(LARGE_COUNT)

        assertEquals(0.0, small.volumeDelta, VOLUME_TOL)
        assertEquals(0.0, large.volumeDelta, VOLUME_TOL)
        assertEquals(small.faceDelta, large.faceDelta)
        assertEquals(small.edgeDelta, large.edgeDelta)
        assertTrue(small.wallsScanned > 0L)
        assertTrue(small.facesChecked > 0L)
        assertEquals(small.wallsScanned, large.wallsScanned, "boreOf scans only cylinder-box faces, not 1,000 unrelated solids")
        assertEquals(small.facesChecked, large.facesChecked, "bored & shifted inspect only changed faces, not 1,000 unrelated solids")
    }

    @Test
    fun edgesNearEditSettlingStaysConstantAcrossTenAndThousandUnrelatedSolids() {
        fun cornerOff(body: Body, corner: Vertex): Body {
            val moved = Vertex(corner.position + Vec3(STRAY_OFF, -STRAY_OFF, STRAY_OFF))
            val changed = body.edges.filter { it.startVertex === corner || it.endVertex === corner }.associateWith { edge ->
                val (from, to) = listOf(edge.startVertex, edge.endVertex).map { if (it === corner) moved else it }
                val line = Line(from.position, (to.position - from.position).normalized())
                Edge(line, 0.0, line.parameter(to.position), from, to)
            }
            return Body(
                body.faces.map { face ->
                    val loops = face.loops.map { loop ->
                        Loop(loop.coedges.map { use -> changed[use.edge]?.let { Coedge(it, use.forward) } ?: use })
                    }
                    Face(face.surface, face.forward, loops, face.name, face.origins)
                },
            )
        }

        val looseBox = boxAt(Vec3.ZERO, Vec3(CUBE_SIDE, CUBE_SIDE, CUBE_SIDE), "loose").let { box ->
            cornerOff(box, box.vertices.first { it.position.x > 5.0 && it.position.y > 5.0 && it.position.z > 5.0 })
        }

        data class Run(val edgesTouched: Long, val strayFacesChecked: Long, val movedVolumeDelta: Double)

        fun runWith(count: Int): Run {
            val body = withUnrelated(looseBox, count)
            val top = assertNotNull(body.faceNamed(looseBox.faces.first { it.bounds.minZ > 9.9 }.name))
            val edgesBefore = EdgesNearEditWork.edgesTouched
            val near = body.laidBeside(listOf(top), Tolerance.DEFAULT)
            val edgesTouched = EdgesNearEditWork.edgesTouched - edgesBefore
            assertTrue(near.body !== body, "loose corner edges were laid")
            assertSame(near.body, body.startOfMoving(top.name, near.body, Tolerance.DEFAULT))

            val strayBefore = EdgesNearEditWork.strayFacesChecked
            val moved = Shells.moveFace(body, top.name, 1.0, Tolerance.DEFAULT).orThrow()
            val strayChecked = EdgesNearEditWork.strayFacesChecked - strayBefore
            val delta = MassProperties.taken(moved, body, top.bounds)
            return Run(edgesTouched, strayChecked, delta)
        }

        val small = runWith(SMALL_COUNT)
        val large = runWith(LARGE_COUNT)

        assertTrue(small.edgesTouched > 0L)
        assertTrue(small.strayFacesChecked > 0L)
        assertEquals(small.edgesTouched, large.edgesTouched, "Settling touches only local edges, not 1,000 unrelated solids")
        assertEquals(small.strayFacesChecked, large.strayFacesChecked, "strayOfMade inspects only changed faces")
        assertEquals(small.movedVolumeDelta, large.movedVolumeDelta, VOLUME_TOL)
    }

    @Test
    fun moveRangeMatchesAcrossTenAndThousandUnrelatedSolids() {
        val block = boxAt(Vec3.ZERO, Vec3(20.0, 20.0, 10.0), "block")
        val hole = Solids.cylinder(2.0, 24.0, "cross", Frame(Vec3(10.0, -2.0, 5.0), Vec3.Z, Vec3.X)).orThrow()
        val withHole = Booleans.subtract(block, hole).orThrow()
        val topName = withHole.faces.single { it.surface is Plane && it.bounds.minZ > 9.9 }.name

        val smallBody = withUnrelated(withHole, SMALL_COUNT, zOffset = -50.0)
        val largeBody = withUnrelated(withHole, LARGE_COUNT, zOffset = -50.0)

        val turnsBeforeSmall = MoveRangeWork.turnFacesChecked
        val smallRange = Shells.moveRange(smallBody, topName)
        val smallTurnFaces = MoveRangeWork.turnFacesChecked - turnsBeforeSmall

        val turnsBeforeLarge = MoveRangeWork.turnFacesChecked
        val largeRange = Shells.moveRange(largeBody, topName)
        val largeTurnFaces = MoveRangeWork.turnFacesChecked - turnsBeforeLarge

        assertEquals(smallTurnFaces, largeTurnFaces, "turnsBetween skips unrelated solids outside the slab")
        assertTrue(abs(smallRange.start - largeRange.start) <= RANGE_TOL, "ranges match: $smallRange vs $largeRange")
        assertEquals(smallRange.endInclusive.isInfinite(), largeRange.endInclusive.isInfinite())
        if (!smallRange.endInclusive.isInfinite()) {
            assertEquals(smallRange.endInclusive, largeRange.endInclusive, RANGE_TOL)
        }
    }
}
