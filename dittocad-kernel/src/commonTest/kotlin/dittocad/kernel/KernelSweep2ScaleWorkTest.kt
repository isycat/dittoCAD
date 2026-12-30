package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.CornerSplits
import dittocad.kernel.construct.GearForm
import dittocad.kernel.construct.GearTeeth
import dittocad.kernel.construct.Gears
import dittocad.kernel.construct.PathPiece
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.RoundsFollowing
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SweepPath
import dittocad.kernel.construct.Tubes
import dittocad.kernel.construct.shiftFaceSweptWhile
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.RunFaces
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Counted 10 vs 1,000 scale tests for [Shells.shiftFaceWhile] (`stepFirst`), [CornerSplits], [RoundsFollowing],
 * [RoundsFollowing], [Gears.profile] (rack `dropShort`), and [Tubes.of] (`PointGrid` dedup and chaining).
 */
class KernelSweep2ScaleWorkTest {
    private val tolerance = Tolerance.DEFAULT

    private fun carriedWithUnrelated(primary: Body, unrelated: Int): Body {
        val extras = (1..unrelated).flatMap { i ->
            box(1.0, 1.0, 1.0, Vec3(100.0 + i * 5.0, 0.0, 0.0), "u$i").faces
        }
        val base = Body(primary.faces + extras)
        base.facesOf
        base.facesAt
        base.shelledHeld.value
        base.faceLevelsHeld.value
        val last = base.faces.last()
        val copy = Face(last.surface, last.forward, last.loops, last.name, last.origins)
        return carriedBody(base, mapOf(last to listOf(copy)), emptyList())
    }

    private fun fourFaceCorner(): Pair<Body, Vertex> {
        val c = Vertex(Vec3(0.0, 0.0, 0.0))
        val vAb = Vertex(Vec3(1.0, 0.0, 0.0))
        val vBc = Vertex(Vec3(0.0, 1.0, 0.0))
        val vCd = Vertex(Vec3(-1.0, 0.0, 0.0))
        val vDa = Vertex(Vec3(0.0, -1.0, 0.0))
        val vOut1 = Vertex(Vec3(1.0, -1.0, 0.0))
        val vOut2 = Vertex(Vec3(1.0, 1.0, 0.0))
        val vOut3 = Vertex(Vec3(-1.0, 1.0, 0.0))
        val vOut4 = Vertex(Vec3(-1.0, -1.0, 0.0))
        fun seg(a: Vertex, b: Vertex): Edge =
            Edge(Line(a.position, (b.position - a.position).normalized()), 0.0, a.position.distanceTo(b.position), a, b)
        fun quad(surface: Plane, name: String, vararg coedges: Coedge): Face =
            Face(surface, true, listOf(Loop(coedges.toList())), FaceName(name))
        val eAb = seg(c, vAb)
        val eBc = seg(c, vBc)
        val eCd = seg(c, vCd)
        val eDa = seg(c, vDa)
        val flat = Plane(Frame.WORLD)
        val tiltedC = Plane(Frame.fromZ(Vec3.ZERO, Vec3(0.0, -0.5, 1.0).normalized()))
        val tiltedD = Plane(Frame.fromZ(Vec3.ZERO, Vec3(0.0, 0.5, 1.0).normalized()))
        val fA = quad(flat, "A", Coedge(eAb, true), Coedge(seg(vAb, vOut1), true), Coedge(seg(vOut1, vDa), true), Coedge(eDa, false))
        val fB = quad(flat, "B", Coedge(eBc, true), Coedge(seg(vBc, vOut2), true), Coedge(seg(vOut2, vAb), true), Coedge(eAb, false))
        val fC = quad(tiltedC, "C", Coedge(eCd, true), Coedge(seg(vCd, vOut3), true), Coedge(seg(vOut3, vBc), true), Coedge(eBc, false))
        val fD = quad(tiltedD, "D", Coedge(eDa, true), Coedge(seg(vDa, vOut4), true), Coedge(seg(vOut4, vCd), true), Coedge(eCd, false))
        return Body(listOf(fA, fB, fC, fD)) to c
    }

    @Test
    fun shiftFaceStepFirstReadsZeroWholeBodyRoundsAcrossTenAndThousandSolids() {
        val part = box(20.0, 20.0, 10.0, Vec3.ZERO, "part")
        fun measure(unrelated: Int): Pair<Double, Long> {
            val carried = carriedWithUnrelated(part, unrelated)
            val rounds0 = RoundWork.readings
            val shifted = Shells.shiftFaceSweptWhile(carried, FaceName("part.top"), Vec3(0.0, 0.0, 2.0), tolerance) { true }!!.orThrow()
            val added = MassProperties.taken(shifted, carried, shifted.bounds)
            return added to (RoundWork.readings - rounds0)
        }
        val small = measure(10)
        val large = measure(1_000)
        assertNear(800.0, small.first, 1e-6, "volume added by shifting top (10)")
        assertNear(small.first, large.first, 1e-9, "volume added identical (10 vs 1,000)")
        assertEquals(0L, small.second, "stepFirst runs zero whole-body round readings (10)")
        assertEquals(0L, large.second, "stepFirst runs zero whole-body round readings (1,000)")
    }

    @Test
    fun cornerSplitsResultAndNonAdjacentReadZeroRunFacesAcrossTenAndThousandSolids() {
        val (cornerBody, apex) = fourFaceCorner()
        val placed: (Vertex, List<Face>, Face) -> Pair<Vec3, Boolean>? = { _, three, _ ->
            when (three.map { it.name.value }.toSet()) {
                setOf("A", "B", "C") -> Vec3(0.2, 0.0, 0.0) to true
                setOf("C", "D", "A") -> Vec3(-1.5, -0.2, 0.0) to true
                setOf("B", "C", "D") -> Vec3(0.0, -0.2, 0.0) to true
                setOf("D", "A", "B") -> Vec3(0.2, 0.0, 0.0) to true
                else -> null
            }
        }
        fun measure(unrelated: Int): Triple<Boolean, Set<String>, Long> {
            val carried = carriedWithUnrelated(cornerBody, unrelated)
            val reads0 = FaceReads.faces
            val batch = CornerSplits.nonAdjacent(carried, listOf(apex))
            assertEquals(listOf(apex), batch)
            val split = CornerSplits(carried, batch, placed, tolerance)
            val after = split.result()
            val reads = FaceReads.faces - reads0
            val made = split.made.single()
            val between = after.facesOn(made).map { it.name.value }.toSet()
            return Triple(after.faces is RunFaces, between, reads)
        }
        val small = measure(10)
        val large = measure(1_000)
        assertTrue(small.first && large.first, "CornerSplits preserves RunFaces")
        assertEquals(setOf("A", "C"), small.second)
        assertEquals(setOf("A", "C"), large.second)
        assertEquals(0L, small.third, "CornerSplits reads zero RunFaces (10)")
        assertEquals(0L, large.third, "CornerSplits reads zero RunFaces (1,000)")
    }

    @Test
    fun roundsFollowingReadsZeroWholeBodyRoundsAndZeroRunFaces() {
        val block = box(20.0, 20.0, 10.0)
        val edge = block.edges.first { abs(it.midpoint.z - 10.0) < 1e-9 && abs(it.midpoint.y) < 1e-9 }
        val filleted = Blends.fillet(block, listOf(edge), 2.0, "f").orThrow()
        fun measure(unrelated: Int): Pair<Long, Long> {
            val carried = carriedWithUnrelated(filleted, unrelated)
            val rounds0 = RoundWork.readings
            val reads0 = FaceReads.faces
            val following = RoundsFollowing(carried, setOf(FaceName("box.top")), 1.0, tolerance).anew()
            assertTrue(following.isNotEmpty(), "fillet beside top follows it")
            return RoundWork.readings - rounds0 to FaceReads.faces - reads0
        }
        val small = measure(10)
        val large = measure(1_000)
        assertEquals(0L, small.first, "zero whole-body round readings (10)")
        assertEquals(0L, large.first, "zero whole-body round readings (1,000)")
        assertEquals(0L, small.second, "zero RunFaces reads (10)")
        assertEquals(0L, large.second, "zero RunFaces reads (1,000)")
    }

    @Test
    fun gearsRackWithManyTeethProducesExpectedLoop() {
        val small = Gears.profile(GearTeeth(2.0, 10, PI / 9), GearForm.Rack(5.0), tolerance).orThrow()
        val large = Gears.profile(GearTeeth(2.0, 100, PI / 9), GearForm.Rack(5.0), tolerance).orThrow()
        val smallPath = small.outer as ProfileLoop.Path
        val largePath = large.outer as ProfileLoop.Path
        assertTrue(smallPath.segments.isNotEmpty())
        assertTrue(largePath.segments.size > smallPath.segments.size * 5)
    }

    @Test
    fun tubesOfBentBarRecoversExactSegments() {
        val bendRadius = 20.0
        val straight = 30.0
        val centre = Vec3(bendRadius, 0.0, straight)
        val halfway = centre + Vec3(-cos(PI / 4), 0.0, sin(PI / 4)) * bendRadius
        val endBend = Vec3(bendRadius, 0.0, straight + bendRadius)
        val path = SweepPath(
            Vec3.ZERO,
            listOf(
                PathPiece.LineTo(Vec3(0.0, 0.0, straight)),
                PathPiece.ArcTo(halfway, centre, Vec3.Y),
                PathPiece.ArcTo(endBend, centre, Vec3.Y),
                PathPiece.LineTo(Vec3(bendRadius + straight, 0.0, straight + bendRadius)),
            ),
        )
        val bar = Solids.sweep(Profile.circle(3.0), Frame.WORLD, path, "s").orThrow()
        val found = Tubes.of(bar, tolerance).orThrow()
        assertNear(3.0, found.radius, 1e-6, "recovered tube radius")
        assertEquals(4, found.segments.size, "recovered two-arc bend bar segments")
    }
}
