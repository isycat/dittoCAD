package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.fittedPin
import dittocad.kernel.boolean.likelyWork
import dittocad.kernel.boolean.withHalvesJoined
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.LandsBetween
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.PlacedSolid
import dittocad.kernel.topology.RunFaces
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.eulerFaces
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.throughs
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Counted 10 vs 1,000 scale tests for carried Euler/through counts, multi-shell and two-operand [BodyCheck.wholeSince],
 * local [withHalvesJoined], [LandsBetween], [DraftShapes.checked], and carried holding-tree queries.
 */
class KernelDeepScaleWorkTest {
    private val tolerance = Tolerance.DEFAULT

    private fun carriedWithUnrelated(primary: Body, unrelated: Int, warmHolding: Boolean = false): Body {
        val extras = (1..unrelated).flatMap { i ->
            box(1.0, 1.0, 1.0, Vec3(100.0 + i * 5.0, 0.0, 0.0), "u$i").faces
        }
        val base = Body(primary.faces + extras)
        base.facesOf
        base.facesAt
        base.shelledHeld.value
        base.faceLevelsHeld.value
        if (warmHolding) base.holdLevelsHeld.value
        val last = base.faces.last()
        val copy = Face(last.surface, last.forward, last.loops, last.name, last.origins)
        return carriedBody(base, mapOf(last to listOf(copy)), emptyList())
    }

    private fun splitCylinderBody(radius: Double, height: Double): Body {
        val bot = Circle(Frame.WORLD, radius)
        val topFrame = Frame(Vec3(0.0, 0.0, height), Vec3.X, Vec3.Y)
        val top = Circle(topFrame, radius)
        val v0 = Vertex(Vec3(radius, 0.0, 0.0))
        val v1 = Vertex(Vec3(-radius, 0.0, 0.0))
        val v2 = Vertex(Vec3(radius, 0.0, height))
        val v3 = Vertex(Vec3(-radius, 0.0, height))
        val b0 = Edge(bot, 0.0, PI, v0, v1)
        val b1 = Edge(bot, PI, TWO_PI, v1, v0)
        val t0 = Edge(top, 0.0, PI, v2, v3)
        val t1 = Edge(top, PI, TWO_PI, v3, v2)
        val s0 = Edge(Line(v0.position, Vec3.Z), 0.0, height, v0, v2)
        val s1 = Edge(Line(v1.position, Vec3.Z), 0.0, height, v1, v3)
        val cyl = Cylinder(Frame.WORLD, radius)
        val half0Loop = Loop(listOf(Coedge(b0, true), Coedge(s1, true), Coedge(t0, false), Coedge(s0, false)))
        val half1Loop = Loop(listOf(Coedge(b1, true), Coedge(s0, true), Coedge(t1, false), Coedge(s1, false)))
        val half0 = Face(cyl, true, listOf(half0Loop), FaceName("c0"))
        val half1 = Face(cyl, true, listOf(half1Loop), FaceName("c1"))
        val topFace = Face(Plane(topFrame), true, listOf(Loop(listOf(Coedge(t0, true), Coedge(t1, true)))), FaceName("ctop"))
        val botFace = Face(Plane(Frame.WORLD), false, listOf(Loop(listOf(Coedge(b1, false), Coedge(b0, false)))), FaceName("cbot"))
        return Body(listOf(half0, half1, topFace, botFace))
    }

    @Test
    fun throughsAndEulerFacesReadZeroRunFacesAcrossTenAndThousandSolids() {
        val holed = Booleans.subtract(
            box(10.0, 10.0, 10.0),
            cylinder(2.0, 12.0, Frame(Vec3(5.0, 5.0, -1.0), Vec3.X, Vec3.Y), "bore"),
        ).orThrow()
        fun measure(unrelated: Int): Triple<Int, Int, Long> {
            val carried = carriedWithUnrelated(holed, unrelated)
            assertTrue(carried.faces is RunFaces)
            val reads0 = FaceReads.faces
            val ways = carried.throughs()
            val euler = carried.eulerFaces
            return Triple(ways, euler, FaceReads.faces - reads0)
        }
        val small = measure(10)
        val large = measure(1_000)
        assertEquals(1, small.first, "holed block has one through-way (10)")
        assertEquals(1, large.first, "holed block has one through-way (1,000)")
        assertEquals(0L, small.third, "throughs reads zero RunFaces (10)")
        assertEquals(0L, large.third, "throughs reads zero RunFaces (1,000)")
        assertEquals(6 * (1_000 - 10), large.second - small.second, "eulerFaces scales cleanly by unrelated boxes")
    }

    @Test
    fun wholeSinceMultiShellAndTwoOperandsStaysBoundedAcrossTenAndThousandSolids() {
        val target = box(20.0, 20.0, 10.0, Vec3.ZERO, "main")
        val edge1 = target.edges.first { abs(it.midpoint.z - 10.0) < 1e-9 && abs(it.midpoint.y) < 1e-9 }
        val edge2 = target.edges.first { abs(it.midpoint.z - 10.0) < 1e-9 && abs(it.midpoint.y - 20.0) < 1e-9 }
        val extraOperand = box(4.0, 4.0, 4.0, Vec3(-50.0, 0.0, 0.0), "other")
        fun measure(unrelated: Int): Triple<Boolean, Long, Long> {
            val before = carriedWithUnrelated(target, unrelated)
            val cut1 = Blends.fillet(before, listOf(edge1), 1.5, "f1", tolerance).orThrow()
            val cut2 = Blends.fillet(cut1, listOf(edge2), 1.5, "f2", tolerance).orThrow()
            assertTrue(cut1.faces is RunFaces && cut2.faces is RunFaces, "fillets carry RunFaces ($unrelated)")
            val reads0 = FaceReads.faces
            val shells0 = CheckWork.shells
            val okTwo = BodyCheck.newFindings(cut1, listOf(before, extraOperand), tolerance).isEmpty()
            val okMulti = BodyCheck.wholeSince(cut2, listOf(before), tolerance)
            return Triple(okTwo && okMulti, CheckWork.shells - shells0, FaceReads.faces - reads0)
        }
        val small = measure(10)
        val large = measure(1_000)
        assertTrue(small.first, "fillets are sound (10)")
        assertTrue(large.first, "fillets are sound (1,000)")
        assertEquals(0L, small.second, "no shell orientation rays needed (10)")
        assertEquals(0L, large.second, "no shell orientation rays needed (1,000)")
        assertEquals(small.third, large.third, "wholeSince reads identical RunFaces for 10 vs 1,000 shells")
    }

    @Test
    fun withHalvesJoinedReadsZeroRunFacesAndMergesHalvesAcrossTenAndThousandSolids() {
        val split = splitCylinderBody(3.0, 10.0)
        val expectedVolume = PI * 3.0 * 3.0 * 10.0
        fun measure(unrelated: Int): Triple<Boolean, Int, Long> {
            val carried = carriedWithUnrelated(split, unrelated)
            val seed = carried.faceCalled(FaceName("c0"))!!
            val reads0 = FaceReads.faces
            val joined = carried.withHalvesJoined(listOf(seed), tolerance)
            val reads = FaceReads.faces - reads0
            val intact = joined.withHalvesJoined(listOf(joined.faceCalled(FaceName("c0"))!!), tolerance)
            assertSame(joined, intact, "already-whole cylinder returns same body")
            return Triple(joined.faces is RunFaces, carried.faces.size - joined.faces.size, reads)
        }
        val small = measure(10)
        val large = measure(1_000)
        assertTrue(small.first && large.first, "withHalvesJoined preserves RunFaces")
        assertEquals(1, small.second, "merges two cylinder halves into one (10)")
        assertEquals(1, large.second, "merges two cylinder halves into one (1,000)")
        assertEquals(0L, small.third, "withHalvesJoined reads zero RunFaces (10)")
        assertEquals(0L, large.third, "withHalvesJoined reads zero RunFaces (1,000)")
        val merged = split.withHalvesJoined(listOf(split.faceCalled(FaceName("c0"))!!), tolerance)
        assertEquals(3, merged.faces.size)
        assertEquals(2, merged.edges.size)
        assertNear(expectedVolume, MassProperties.of(merged).volume, 1e-6, "merged cylinder volume")
    }

    @Test
    fun landsBetweenReadsZeroRunFacesAcrossTenAndThousandSolids() {
        val cyl = cylinder(3.0, 10.0, Frame.WORLD, "post")
        val sideName = cyl.faces.single { it.surface is Cylinder }.name
        fun measure(unrelated: Int): Long {
            val carried = carriedWithUnrelated(cyl, unrelated)
            val reads0 = FaceReads.faces
            val landed = LandsBetween(carried, tolerance) { a, _ -> a.name }.putBack(setOf(sideName))
            assertEquals(null, landed)
            return FaceReads.faces - reads0
        }
        assertEquals(0L, measure(10), "LandsBetween reads zero RunFaces (10)")
        assertEquals(0L, measure(1_000), "LandsBetween reads zero RunFaces (1,000)")
    }

    @Test
    fun carriedHoldingQueriesReadZeroRunFacesAcrossTenAndThousandSolids() {
        val holder = Booleans.subtract(
            box(10.0, 10.0, 10.0),
            cylinder(2.0, 12.0, Frame(Vec3(5.0, 5.0, -1.0), Vec3.X, Vec3.Y), "bore"),
        ).orThrow()
        val pin = cylinder(2.0, 10.0, Frame(Vec3(5.0, 5.0, 0.0), Vec3.X, Vec3.Y), "pin")
        fun measure(unrelated: Int): Triple<Long, List<Double>, Long> {
            val carried = carriedWithUnrelated(holder, unrelated, warmHolding = true)
            val reads0 = FaceReads.faces
            assertTrue(fittedPin(pin, Transform.IDENTITY, carried, Transform.IDENTITY))
            val work = likelyWork(pin, Transform.IDENTITY, carried, Transform.IDENTITY)
            val cuts = PlacedSolid(carried, Transform.IDENTITY).cuts(pin.extent, Vec3.Z)
            return Triple(work, cuts, FaceReads.faces - reads0)
        }
        val small = measure(10)
        val large = measure(1_000)
        assertEquals(small.first, large.first, "likelyWork identical for 10 vs 1,000")
        assertTrue(small.second.isNotEmpty(), "cuts finds local box Z limits")
        assertEquals(small.second, large.second, "PlacedSolid.cuts identical for 10 vs 1,000")
        assertEquals(0L, small.third, "holding queries read zero RunFaces (10)")
        assertEquals(0L, large.third, "holding queries read zero RunFaces (1,000)")
    }
}
