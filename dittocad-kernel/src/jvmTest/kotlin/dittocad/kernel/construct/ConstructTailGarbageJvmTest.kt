package dittocad.kernel.construct

import dittocad.kernel.Alone
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Counts allocations for `LeaningWalls`, `Screw`, `Strips.chainOf`, and `Border.coveredBy` to prove O(deg)/O(N)
 * scaling without full-body walks, closure churn, or quadratic set copies.
 */
@Alone
class ConstructTailGarbageJvmTest {
    private val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
    private var sink = 0.0

    @Test
    fun leaningWallsDoesNotGrowWithUnrelatedFaces() {
        val (smallBody, smallTop) = bodyWithUnrelatedBoxes(10)
        val (largeBody, largeTop) = bodyWithUnrelatedBoxes(200)
        val smallBytes = bytesPerCall(50, 200) {
            val walls = LeaningWalls(smallBody, 1.0, Tolerance.DEFAULT)
            if (walls.smooth(smallTop) || walls.leaning(smallTop).isNotEmpty()) sink += 1.0
        }
        val largeBytes = bytesPerCall(50, 200) {
            val walls = LeaningWalls(largeBody, 1.0, Tolerance.DEFAULT)
            if (walls.smooth(largeTop) || walls.leaning(largeTop).isNotEmpty()) sink += 1.0
        }
        assertTrue(
            largeBytes <= smallBytes * 2 + 512L,
            "LeaningWalls grew with unrelated faces: $smallBytes B (10 boxes) vs $largeBytes B (200 boxes)",
        )
    }

    @Test
    fun screwScalesLinearlyInAllocationsWithoutClosures() {
        val start = Vertex(Vec3(5.0, 0.0, 0.0))
        val end = Vertex(Vec3(5.0, 0.0, 20.0))
        val smallBytes = bytesPerCall(20, 50) {
            val screw = Screw(Transform.IDENTITY, Vec3.ZERO, Vec3(0.0, 0.0, 1.0), 20.0, 2.0 * TWO_PI, 20)
            sink += screw.rail(start, end, Tolerance.DEFAULT).end
        }
        val largeBytes = bytesPerCall(10, 20) {
            val screw = Screw(Transform.IDENTITY, Vec3.ZERO, Vec3(0.0, 0.0, 1.0), 20.0, 8.0 * TWO_PI, 200)
            sink += screw.rail(start, end, Tolerance.DEFAULT).end
        }
        val smallPerRow = smallBytes / 20.0
        val largePerRow = largeBytes / 200.0
        assertTrue(
            largePerRow <= smallPerRow * 2.0,
            "Screw grew super-linearly: $smallPerRow B/row (20) vs $largePerRow B/row (200)",
        )
    }

    @Test
    fun stripsChainOfScalesLinearlyWithChainLength() {
        val smallPrism = Solids.extrude(Profile.regularPolygon(100.0, 12), Frame.WORLD, 1.0, "s").orFail()
        val largePrism = Solids.extrude(Profile.regularPolygon(100.0, 120), Frame.WORLD, 1.0, "l").orFail()
        val smallSide = checkNotNull(smallPrism.faceNamed(FaceName("s.${ExtrusionRoles.side(0, 0)}")))
        val largeSide = checkNotNull(largePrism.faceNamed(FaceName("l.${ExtrusionRoles.side(0, 0)}")))
        smallPrism.facesOn(smallSide.edges.first())
        largePrism.facesOn(largeSide.edges.first())
        assertEquals(12, Strips.chainOf(smallPrism, smallSide).size)
        assertEquals(120, Strips.chainOf(largePrism, largeSide).size)

        val smallBytes = bytesPerCall(20, 50) { sink += Strips.chainOf(smallPrism, smallSide).size }
        val largeBytes = bytesPerCall(10, 20) { sink += Strips.chainOf(largePrism, largeSide).size }
        val smallPerFace = smallBytes / 12.0
        val largePerFace = largeBytes / 120.0
        assertTrue(
            largePerFace <= smallPerFace * 2.0,
            "Strips.chainOf grew super-linearly: $smallPerFace B/face (12) vs $largePerFace B/face (120)",
        )
    }

    @Test
    fun borderCoveredByAllocatesBoundedBytes() {
        val stroke = WallStroke(Vec2(4.0, -3.0), Vec2(4.0, 3.0), 2.0)
        val border = Border(Traced.Line(Vec2(0.0, 2.0), Vec2(1.0, 0.0)), 10.0)
        val each = bytesPerCall(200, 1_000) { sink += border.coveredBy(stroke).size }
        assertTrue(each <= MAX_COVERED_BYTES, "$each bytes allocated per Border.coveredBy call")
    }

    private fun bytesPerCall(warmup: Int, rounds: Int, block: () -> Unit): Long {
        repeat(warmup) { block() }
        val threadId = Thread.currentThread().threadId()
        val before = bean.getThreadAllocatedBytes(threadId)
        repeat(rounds) { block() }
        return (bean.getThreadAllocatedBytes(threadId) - before) / rounds
    }

    private fun bodyWithUnrelatedBoxes(count: Int): Pair<Body, Face> {
        val seed = Solids.box(Vec3(4.0, 4.0, 4.0), "seed", Frame.WORLD).orFail()
        val faces = ArrayList<Face>(seed.faces.size + count * 6)
        faces.addAll(seed.faces)
        for (i in 0 until count) {
            val box = Solids.box(Vec3(1.0, 1.0, 1.0), "b$i", Frame.WORLD.copy(origin = Vec3(10.0 + i * 3.0, 0.0, 0.0))).orFail()
            faces.addAll(box.faces)
        }
        val body = Body(faces)
        val top = checkNotNull(body.faceNamed(FaceName("seed.${ExtrusionRoles.TOP}")))
        body.facesOn(top.edges.first())
        return body to top
    }

    private companion object {
        const val MAX_COVERED_BYTES = 2_048L
    }
}
