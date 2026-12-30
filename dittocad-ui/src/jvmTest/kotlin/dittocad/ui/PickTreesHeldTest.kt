package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import dittocad.viewport.EdgeKey
import dittocad.viewport.Projector
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pick and snap trees hold packed primitive arrays with no per-piece lookup array and no [Pair]/[Vec3] per snap place:
 * [PieceRun] maps piece indices to edges in one integer per edge (independent of piece count), [SightTree] packs node
 * bounds and indices under 10 bytes per item, and [SnapPlaces] packs coordinates and kinds in 25 bytes per place.
 */
class PickTreesHeldTest {
    private val sampleEdge = Solids.box(Vec3(10.0, 10.0, 10.0), "box").orThrow().edges.first()

    private fun drawnEdges(pointsPerEdge: Int): List<Pickables.Drawn> = List(EDGES) { edge ->
        val points = if (edge % 5 == 0) {
            emptyList()
        } else {
            List(pointsPerEdge) { step -> Vec3(edge.toDouble(), step.toDouble(), 0.0) }
        }
        Pickables.Drawn(EdgeKey("b$edge", sampleEdge, emptySet()), points, emptyList())
    }

    @Test
    fun aPieceRunMapsPiecesInOneIntPerEdgeIndependentOfPieceCount() {
        val fewEdges = drawnEdges(FEW_POINTS)
        val manyEdges = drawnEdges(MANY_POINTS)
        val few = PieceRun(fewEdges)
        val many = PieceRun(manyEdges)
        for (run in listOf(few, many)) {
            var piece = 0
            for (drawn in run.edges) {
                for (start in 0 until maxOf(0, drawn.points.size - 1)) {
                    assertEquals(drawn, run.edgeOf(piece), "edge of piece $piece")
                    assertEquals(start, run.startOf(piece), "start of piece $piece")
                    piece++
                }
            }
        }
        val fewTree = arraysHeld(few.tree)
        val manyTree = arraysHeld(many.tree)
        val fewNonTree = arraysHeld(few).filterKeys { it !in fewTree }.values.sum()
        val manyNonTree = arraysHeld(many).filterKeys { it !in manyTree }.values.sum()
        val expected = (EDGES + 1).toLong() * Int.SIZE_BYTES
        assertEquals(expected, fewNonTree, "few-piece run keeps one Int per edge plus sentinel")
        assertEquals(expected, manyNonTree, "many-piece run keeps the exact same non-tree index bytes")
    }

    @Test
    fun aSightTreePacksUnderTenBytesAnItemAndFindsBeyondTwoByteIndices() {
        val points = List(ITEMS) { Vec3(it.toDouble(), 0.0, 0.0) }
        val bytes = arraysHeld(SightTree.ofPoints(points)).values.sum()
        assertTrue(bytes < TEN * ITEMS, "$bytes bytes kept for $ITEMS items")

        val many = Char.MAX_VALUE.code + 2
        val bigPoints = List(many) { Vec3(it.toDouble(), 0.0, 0.0) }
        val bigTree = SightTree.ofPoints(bigPoints)
        for (item in listOf(0, many - 2, many - 1)) {
            val target = bigPoints[item]
            val camera = Camera.framing(Aabb(target - Vec3(5.0, 5.0, 5.0), target + Vec3(5.0, 5.0, 5.0)))
            val projector = Projector(camera, WIDTH, HEIGHT)
            val pixel = checkNotNull(camera.project(target, WIDTH, HEIGHT)).pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }
            val hits = HashSet<Int>()
            bigTree.near(projector, pixel, REACH, { hits += it })
            assertTrue(item in hits, "item $item found in tree of $many items")
        }
    }

    @Test
    fun snapPlacesPackCoordinatesAndKindsWithoutPerPlaceObjects() {
        val corners = List(ITEMS / 3) { Vec3(it.toDouble(), 1.0, 2.0) }
        val middles = List(ITEMS / 3) { Vec3(it.toDouble(), 3.0, 4.0) }
        val centres = List(ITEMS - corners.size - middles.size) { Vec3(it.toDouble(), 5.0, 6.0) }
        val packed = SnapPlaces.of(corners, middles, centres)
        assertEquals(ITEMS, packed.size)
        val expected = corners.map { it to Snapped.VERTEX } +
            middles.map { it to Snapped.MIDPOINT } +
            centres.map { it to Snapped.CENTRE }
        for (i in expected.indices) {
            assertEquals(expected[i].first, packed.point(i), "point $i")
            assertEquals(expected[i].second, packed.kind(i), "kind $i")
        }
        val bytes = arraysHeld(packed).values.sum()
        assertEquals(ITEMS.toLong() * (3L * Double.SIZE_BYTES + Byte.SIZE_BYTES), bytes)
    }

    private companion object {
        const val EDGES = 20
        const val FEW_POINTS = 4
        const val MANY_POINTS = 200
        const val ITEMS = 1000
        const val TEN = 10L
        const val WIDTH = 400
        const val HEIGHT = 400
        const val REACH = 4f
    }
}
