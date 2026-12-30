package dittocad.kernel

import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Scan
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.branchNear
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.math.anyHolding
import dittocad.kernel.math.anyMeeting
import dittocad.kernel.math.countHoldingX
import dittocad.kernel.math.distanceTo
import dittocad.kernel.math.nearestPairs
import dittocad.kernel.math.sumNearPlane
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.EdgesWeighed
import dittocad.kernel.topology.PlacedOverlap
import dittocad.kernel.topology.PlacedSolid
import dittocad.kernel.topology.SurfaceClearance
import dittocad.kernel.topology.insideSpans
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Exactness and scale tests for allocation-free BoxTree queries, NearestPairs, Body/Face location, and Marcher walks.
 */
class QueryAndMarchExactTest {
    private val fit = Tolerance.DEFAULT

    private fun boxGrid(count: Int): List<Aabb> = List(count) { i ->
        val x = (i % 8) * 2.0
        val y = ((i / 8) % 8) * 2.0
        val z = (i / 64) * 2.0
        Aabb(x, y, z, x + 1.5, y + 1.5, z + 1.5)
    }

    @Test
    fun boxTreeSearchMatchesMaterializedLists() {
        val boxes = boxGrid(64)
        val tree = BoxTree(boxes)
        val points = listOf(Vec3(0.5, 0.5, 0.5), Vec3(4.2, 6.3, 0.7), Vec3(99.0, 99.0, 99.0))
        for (p in points) {
            val expected = tree.holding(p, 0.25)
            val collected = ArrayList<Int>()
            tree.anyHolding(p, 0.25) { index ->
                collected += index
                false
            }
            assertEquals(expected, collected.sorted())
            val counted = tree.countHoldingX(p.x) { it % 2 == 0 }
            val expectedX = boxes.indices.count { p.x in boxes[it].minX..boxes[it].maxX && it % 2 == 0 }
            assertEquals(expectedX, counted)
        }

        val origin = Vec3(-1.0, 0.75, 0.75)
        val dir = Vec3(1.0, 0.4, 0.1).normalized()
        val expectedMeet = tree.meeting(origin, dir, 30.0, 0.1)
        val bruteMeet = boxes.indices.filter { boxes[it].meetsSegment(origin, dir, 30.0, 0.1) }
        assertEquals(bruteMeet, expectedMeet)
        val viaAny = ArrayList<Int>()
        tree.anyMeeting(origin, dir, 30.0, 0.1) { index ->
            viaAny += index
            false
        }
        assertEquals(bruteMeet, viaAny.sorted())

        val planePoint = Vec3(3.0, 3.0, 0.75)
        val planeNormal = Vec3(0.6, 0.8, 0.0).normalized()
        val scan = Scan(planePoint, planeNormal, Vec3.Z, null) { Vec3.ZERO }
        val expectedPlane = tree.where { !scan.clears(it, 0.1) }
        val brutePlane = boxes.indices.filter { !scan.clears(boxes[it], 0.1) }
        assertEquals(brutePlane, expectedPlane)
        val planeSum = tree.sumNearPlane(planePoint, planeNormal, 0.1) { it + 1 }
        assertEquals(brutePlane.sumOf { it + 1 }, planeSum)
    }

    @Test
    fun nearestPairsMatchesBruteForceUnderTransform() {
        val boxes = boxGrid(64)
        val tree = BoxTree(boxes)
        val otherBoxes = boxGrid(32)
        val otherTree = BoxTree(otherBoxes)
        val move = Transform.translation(Vec3(0.25, -0.5, 0.1)) after Transform.rotation(Vec3.Z, PI / 7.0)
        var best = Double.POSITIVE_INFINITY
        var bestPair = -1 to -1
        tree.nearestPairs(otherTree, move, { best }) { i, j ->
            val gap = boxes[i].distanceTo(move.placed(otherBoxes[j]))
            if (gap < best) {
                best = gap
                bestPair = i to j
            }
        }
        var bruteBest = Double.POSITIVE_INFINITY
        for (i in boxes.indices) {
            for (j in otherBoxes.indices) {
                val gap = boxes[i].distanceTo(move.placed(otherBoxes[j]))
                if (gap < bruteBest) bruteBest = gap
            }
        }
        assertTrue(bestPair.first >= 0)
        assertNear(bruteBest, best, relative = 1e-12, what = "nearestPairs minimum distance")
    }

    @Test
    fun bodyAndFaceLocateMatchAcrossAnalyticAndSplineSolids() {
        val box = Solids.box(Vec3(10.0, 8.0, 6.0), "box").orThrow()
        assertEquals(Containment.INSIDE, box.locate(Vec3(5.0, 4.0, 3.0), fit))
        assertEquals(Containment.BOUNDARY, box.locate(Vec3(0.0, 4.0, 3.0), fit))
        assertEquals(Containment.OUTSIDE, box.locate(Vec3(12.0, 4.0, 3.0), fit))
        val spans = assertNotNull(box.insideSpans(Vec3(5.0, 4.0, 3.0), Vec3.X, fit))
        assertEquals(1, spans.size)
        assertNear(-5.0, spans.single().start, relative = 1e-9)
        assertNear(5.0, spans.single().endInclusive, relative = 1e-9)

        val loft = Solids.loft(
            listOf(
                LoftSection.Planar(Profile.rectangle(20.0, 16.0, Vec2(-10.0, -8.0)), Frame.WORLD),
                LoftSection.Planar(Profile.circle(7.0), Frame(Vec3(0.0, 0.0, 12.0), Vec3.X, Vec3.Y)),
            ),
            "loft",
        ).orThrow()
        assertEquals(Containment.INSIDE, loft.locate(Vec3(0.0, 0.0, 6.0), fit))
        assertEquals(Containment.OUTSIDE, loft.locate(Vec3(15.0, 0.0, 6.0), fit))
        val splineFace = loft.faces.first { it.surface is BSplineSurface }
        val onFace = splineFace.edges.first().midpoint
        assertEquals(Containment.BOUNDARY, loft.locate(onFace, fit))

        val movedBox = Transform.translation(Vec3(13.0, 0.0, 0.0))
        val clearance = SurfaceClearance(fit)
        val gap = assertNotNull(clearance.between(box, box, Transform.IDENTITY, movedBox))
        assertNear(3.0, gap.distance, relative = 1e-9, what = "box clearance gap")

        val overlap = assertNotNull(
            PlacedOverlap(fit).volume(
                PlacedSolid(box, Transform.IDENTITY),
                PlacedSolid(box, Transform.translation(Vec3(6.0, 0.0, 0.0))),
            ),
        ).orThrow()
        assertNear(4.0 * 8.0 * 6.0, overlap, relative = 1e-6, what = "overlap volume")
    }

    @Test
    fun marcherTraceMatchesExactCylinderSplineIntersection() {
        val knotsU = List(4) { 0.0 } + List(7) { it + 1.0 } + List(4) { 8.0 }
        val knotsV = List(4) { 0.0 } + List(3) { it + 1.0 } + List(4) { 4.0 }
        val net = List(11) { i ->
            List(7) { j -> Vec3(i * 0.8, j * 0.8, 0.4 * sin(i * 0.7) + 0.2 * cos(j * 0.8)) }
        }
        val wall = BSplineSurface(3, 3, knotsU, knotsV, net)
        val cylinder = Cylinder(Frame.fromZ(Vec3(4.0, 2.4, 0.0), Vec3.Z), 0.7)
        val plane = Plane(Frame(Vec3(0.0, 0.0, 0.1), Vec3.X, Vec3.Y))
        val region = Aabb(Vec3(2.5, 1.0, -2.0), Vec3(5.5, 3.8, 2.0))
        val seed = Vec3(4.7, 2.4, wall.point(wall.parameters(Vec3(4.7, 2.4, 0.0))).z)
        val ring = assertNotNull(branchNear(cylinder, wall, seed, region))
        assertTrue(ring.trace.closed)
        assertTrue(ring.trace.points.size >= 8)
        for (p in ring.trace.points) {
            assertTrue(abs(cylinder.signedDistance(p)) <= fit.linear)
            assertTrue(abs(wall.signedDistance(p)) <= fit.linear)
        }
        val open = assertNotNull(branchNear(plane, wall, Vec3(4.0, 2.4, 0.1), region))
        assertTrue(open.trace.points.size >= 4)
        for (p in open.trace.points) {
            assertTrue(abs(plane.signedDistance(p)) <= fit.linear)
            assertTrue(abs(wall.signedDistance(p)) <= fit.linear)
        }
    }

    @Test
    fun locateAndClearanceWorkDoesNotGrowWithUnrelatedFaces() {
        val base = Solids.box(Vec3(6.0, 6.0, 6.0), "base").orThrow()
        val probe = Solids.box(Vec3(2.0, 2.0, 2.0), "probe", Frame(Vec3(-4.0, 2.0, 2.0), Vec3.X, Vec3.Y)).orThrow()
        val work = listOf(10, 1_000).map { unrelated ->
            val extra = (1..unrelated).flatMap { index ->
                val at = Frame(Vec3(20.0 + 5.0 * index, 0.0, 0.0), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "other$index", at).orThrow().faces
            }
            val body = Body(base.faces + extra)
            val edgesBefore = EdgesWeighed.count
            assertEquals(Containment.INSIDE, body.locate(Vec3(3.0, 3.0, 3.0), fit))
            assertEquals(Containment.BOUNDARY, body.locate(Vec3(0.0, 3.0, 3.0), fit))
            assertEquals(Containment.OUTSIDE, body.locate(Vec3(-1.0, 3.0, 3.0), fit))
            val edgesDelta = EdgesWeighed.count - edgesBefore
            val clearance = SurfaceClearance(fit)
            val gap = assertNotNull(clearance.between(body, probe))
            assertNear(2.0, gap.distance, relative = 1e-9)
            edgesDelta to clearance.measured
        }
        assertEquals(work.first(), work.last(), "locate and clearance work does not grow between 10 and 1,000 unrelated boxes")
    }
}
