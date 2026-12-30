package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.PiercingWork
import dittocad.kernel.check.Piercings
import dittocad.kernel.check.StoppedRoundWork
import dittocad.kernel.check.StoppedRounds
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.mesh.MeshCorners
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Counted work and exactness tests for [MeshCorners], [Piercings], [StoppedRounds], and [Vec3]:
 * - [StoppedRounds] iterates the smaller adjacent face's edges via `facesOf` in O(min(|a|, |b|)), invariant to
 *   unrelated holes on the larger adjacent face.
 * - [Piercings] indexes each face's vertices at most once per run instead of re-scanning all face edges per pair.
 * - [FaceMesh.centroid], [MeshCorners], and [Vec3.anyPerpendicular] preserve exact numerical results.
 */
class TessellatorAndCheckWorkTest {
    private val tessellator = Tessellator(CHORD)

    private fun stripPlate(holes: Int): Body {
        val width = (holes + 1) * HOLE_STEP
        val corners = listOf(Vec2(0.0, 0.0), Vec2(width, 0.0), Vec2(width, STRIP_HEIGHT), Vec2(0.0, STRIP_HEIGHT))
        val outer = ProfileLoop.Path(corners[0], (1..3).map { Segment.LineTo(corners[it]) } + Segment.LineTo(corners[0]))
        val rounds = (0 until holes).map { ProfileLoop.Round(Vec2((it + 1) * HOLE_STEP, STRIP_HEIGHT / 2.0), HOLE_RADIUS) }
        return Solids.extrude(Profile(outer, rounds), Frame.WORLD, PLATE_HEIGHT, "strip").orThrow()
    }

    @Test
    fun stoppedRoundsEdgeChecksDoNotGrowWithUnrelatedHolesOnAdjacentFace() {
        val checks = listOf(FEW_HOLES, MANY_HOLES).map { holes ->
            val plate = stripPlate(holes)
            val top = plate.faces.single { it.surface is Plane && it.bounds.minZ > PLATE_HEIGHT - 1.0 }
            val front = plate.faces.single { it.surface is Plane && it.bounds.maxY < 1.0 }
            val shared = top.edges.single { edge -> front in plate.facesOf.getValue(edge) }
            val filleted = Blends.fillet(plate, listOf(shared), 1.0, "round").orThrow()
            val start = StoppedRoundWork.edgeChecks
            val stopped = StoppedRounds.of(filleted)
            val count = StoppedRoundWork.edgeChecks - start
            assertEquals(emptyList(), stopped, "$holes holes: full-edge fillet is not stopped")
            count
        }
        val (few, many) = checks
        assertTrue(few > 0L, "stopped-round check ran: $checks")
        assertEquals(few, many, "edge checks depend on the smaller side face (front), not the 10x holes on top: $checks")
    }

    @Test
    fun piercingsBuildsEachFaceVertexSetAtMostOnce() {
        val drum = Solids.cylinder(DRUM_RADIUS, DRUM_HEIGHT, "drum", Frame.WORLD).orThrow()
        val bore = Solids.cylinder(
            BORE_RADIUS,
            DRUM_RADIUS * 3.0,
            "bore",
            Frame(Vec3(0.0, -DRUM_RADIUS * 1.5, DRUM_HEIGHT / 2.0), Vec3.Z, Vec3.X),
        ).orThrow()
        val bored = Booleans.subtract(drum, bore).orThrow()
        val start = PiercingWork.faceEdgeScans
        val piercing = Piercings(Tolerance.DEFAULT).of(bored)
        val scans = PiercingWork.faceEdgeScans - start
        assertNull(piercing, "sound bored drum has no piercings")
        val maxOncePerFace = bored.faces.sumOf { it.edges.size }.toLong()
        assertTrue(scans <= maxOncePerFace, "face edges scanned at most once per face ($scans <= $maxOncePerFace)")
    }

    @Test
    fun faceMeshCentroidAndMeshCornersAreExact() {
        val block = box(10.0, 20.0, 30.0, Vec3(1.0, 2.0, 3.0), "block")
        val mesh = tessellator.mesh(block).orThrow()
        val top: FaceMesh = mesh.faces.single { it.face.bounds.minZ > 32.0 }
        val centroid = checkNotNull(top.centroid)
        assertTrue(centroid.distanceTo(Vec3(6.0, 12.0, 33.0)) < 1e-9, "top centroid: $centroid")

        val smallA = MeshCorners.of(intArrayOf(0, 1, 2, 2, 3, 0))
        val smallB = MeshCorners.of(intArrayOf(0, 1, 2, 2, 3, 0))
        val smallDiff = MeshCorners.of(intArrayOf(0, 1, 2, 2, 4, 0))
        assertTrue(smallA.contentEquals(smallA))
        assertTrue(smallA.contentEquals(smallB))
        assertFalse(smallA.contentEquals(smallDiff))
        assertContentEquals(intArrayOf(0, 1, 2, 2, 3, 0), smallA.toIntArray())
        val visited = mutableListOf<Int>()
        smallA.forEach { visited.add(it) }
        assertEquals(listOf(0, 1, 2, 2, 3, 0), visited)

        val largeArr = intArrayOf(0, Char.MAX_VALUE.code + 1, 2)
        val largeA = MeshCorners.of(largeArr)
        val largeB = MeshCorners.of(largeArr.copyOf())
        assertTrue(largeA.contentEquals(largeB))
        assertFalse(largeA.contentEquals(smallA))
        assertContentEquals(largeArr, largeA.toIntArray())
    }

    @Test
    fun vec3AnyPerpendicularIsUnitAndOrthogonal() {
        val vectors = listOf(
            Vec3(1.0, 5.0, 9.0),
            Vec3(5.0, 1.0, 9.0),
            Vec3(5.0, 9.0, 1.0),
            Vec3(-2.0, -3.0, -7.0),
            Vec3.X,
            Vec3.Y,
            Vec3.Z,
        )
        vectors.forEach { v ->
            val p = v.anyPerpendicular()
            assertTrue(abs(p.length - 1.0) < 1e-12, "$v -> $p unit length")
            assertTrue(abs(v dot p) < 1e-12, "$v dot $p == 0")
        }
        assertFailsWith<IllegalArgumentException> { Vec3.ZERO.anyPerpendicular() }
    }

    private companion object {
        const val CHORD = 0.05
        const val HOLE_STEP = 10.0
        const val STRIP_HEIGHT = 20.0
        const val PLATE_HEIGHT = 10.0
        const val HOLE_RADIUS = 1.5
        const val FEW_HOLES = 10
        const val MANY_HOLES = 100
        const val DRUM_RADIUS = 20.0
        const val DRUM_HEIGHT = 40.0
        const val BORE_RADIUS = 4.0
    }
}
