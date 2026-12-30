package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.boolean.withSplitEdgesJoined
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Framed
import dittocad.kernel.geometry.KeptEvaluations
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Recent
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.geometry.knotsKeptLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Counted work and exactness tests for the per-thread evaluation cache ([KeptEvaluations]), the flat two-generation
 * cache ([Recent]), multi-step [BodyCheck] run-tree diffing, planar loop-tree lookup, and [Simplifier] edge joining.
 */
class HotCachesAndCheckWorkTest {
    private class CountedKey(val id: Int) {
        var hashes = 0
        var comparisons = 0

        override fun hashCode(): Int {
            hashes++
            return id * 31
        }

        override fun equals(other: Any?): Boolean {
            comparisons++
            return other is CountedKey && id == other.id
        }
    }

    private fun patch(): BSplineSurface {
        val knots = listOf(0.0, 0.0, 0.0, 0.0, 0.5, 1.0, 1.0, 1.0, 1.0)
        val n = knots.size - 4
        val net = List(n) { i -> List(n) { j -> Vec3(i * 2.0, j * 2.0, sin(i * 0.7) * cos(j * 0.6)) } }
        return BSplineSurface(3, 3, knots, knots, net)
    }

    private fun shaft(steps: Int): Body {
        val rings = (0 until steps).flatMap { step ->
            val (low, high) = (2 * step).toDouble() to (2 * step + 1).toDouble()
            listOf(Vec2(1.0, low), Vec2(1.0, high), Vec2(2.0, high), Vec2(2.0, high + 1))
        }
        val points = listOf(Vec2(0.0, 0.0)) + rings + Vec2(0.0, 2.0 * steps)
        return Solids.revolve(Profile.polygon(points), Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "s").orThrow()
    }

    @Test
    fun keptEvaluationsCachesTwoPointsPerSurfaceAndHonorsBitIdentityAndForget() {
        forgetLately()
        val groups = ownerGroups()
        val (first, colliding) = groups.first { it.size >= 2 }
        val second = groups.first { it.first().base != first.base }.first()

        val a = first.keeping(0.25, 0.75)
        a[Framed.POINT] = 1.0
        val b = first.keeping(0.5, 0.125)
        b[Framed.POINT] = 2.0
        val other = second.keeping(0.25, 0.75)
        other[Framed.POINT] = 9.0

        assertEquals(1.0, assertNotNull(first.held(0.25, 0.75))[Framed.POINT])
        assertEquals(2.0, assertNotNull(first.held(0.5, 0.125))[Framed.POINT])
        assertEquals(9.0, assertNotNull(second.held(0.25, 0.75))[Framed.POINT])

        // Two surfaces mapping to the same set coexist via 2-way associativity and isolate forget().
        first.forget()
        first.keeping(0.25, 0.75)[Framed.POINT] = 3.0
        colliding.keeping(0.25, 0.75)[Framed.POINT] = 7.0
        assertEquals(3.0, assertNotNull(first.held(0.25, 0.75))[Framed.POINT])
        assertEquals(7.0, assertNotNull(colliding.held(0.25, 0.75))[Framed.POINT])
        first.forget()
        assertNull(first.held(0.25, 0.75))
        assertEquals(7.0, assertNotNull(colliding.held(0.25, 0.75))[Framed.POINT])

        // -0.0 and +0.0 are distinct by IEEE bit identity (matching Double.compareTo).
        val zero = KeptEvaluations()
        zero.keeping(0.0, 0.0)[Framed.POINT] = 5.0
        assertNotNull(zero.held(0.0, 0.0))
        assertNull(zero.held(-0.0, 0.0))

        // forget() left the other set's instance intact; forgetLately() clears all slots.
        assertEquals(9.0, assertNotNull(second.held(0.25, 0.75))[Framed.POINT])
        forgetLately()
        assertNull(second.held(0.25, 0.75))
        assertNull(colliding.held(0.25, 0.75))

        // Alternating between two points on one BSplineSurface hits both slots without re-evaluating sums.
        val surface = patch()
        val uv1 = Vec2(0.3, 0.4)
        val uv2 = Vec2(0.7, 0.6)
        val before = surface.evaluations
        val expected1 = surface.point(uv1) to surface.normal(uv1)
        val expected2 = surface.point(uv2) to surface.normal(uv2)
        repeat(20) {
            assertEquals(expected1.first, surface.point(uv1))
            assertEquals(expected1.second, surface.normal(uv1))
            assertEquals(expected2.first, surface.point(uv2))
            assertEquals(expected2.second, surface.normal(uv2))
        }
        assertEquals(2L, surface.evaluations - before, "two alternating (u, v) points should evaluate once each")
    }

    @Test
    fun collidingSurfacesReuseOnlyTheirOwnPointSlots() {
        forgetLately()
        try {
            val (first, second) = ownerGroups().first { it.size >= 2 }
            val slots = first.keepPair(1.0)
            second.keepPair(3.0)
            first.checkPair(1.0)
            second.checkPair(3.0)
            val refreshed = first.keeping(0.25, 0.75)
            assertSame(slots.first, refreshed)
            refreshed[Framed.POINT] = 5.0
            first.checkPair(5.0, 2.0)
            val replacement = first.keeping(0.0, 1.0)
            replacement[Framed.POINT] = 6.0
            assertSame(replacement, first.held(0.0, 1.0))
            if (replacement === slots.first) {
                assertNull(first.held(0.25, 0.75))
                assertEquals(2.0, assertNotNull(first.held(0.5, 0.125))[Framed.POINT])
            } else {
                assertSame(slots.second, replacement)
                assertNull(first.held(0.5, 0.125))
                assertEquals(5.0, assertNotNull(first.held(0.25, 0.75))[Framed.POINT])
            }
            second.checkPair(3.0)
            first.forget()
            first.checkEmpty()
            second.checkPair(3.0)
        } finally {
            forgetLately()
        }
    }

    @Test
    fun aThirdSurfaceReplacesBothPointsOfJustOneOwner() {
        forgetLately()
        try {
            val (first, second, third) = ownerGroups().first { it.size >= 3 }
            val a = first.keepPair(1.0)
            val b = second.keepPair(3.0)
            first.checkPair(1.0)
            second.checkPair(3.0)
            val c = third.keepPair(5.0)
            third.checkPair(5.0)
            val removedFirst = first.held(0.25, 0.75) == null
            val removed = if (removedFirst) first else second
            val reused = if (removedFirst) a else b
            assertTrue(c.first === reused.first || c.first === reused.second)
            assertTrue(c.second === reused.first || c.second === reused.second)
            removed.checkEmpty()
            removed.forget()
            third.checkPair(5.0)
            third.forget()
            third.checkEmpty()
            if (removedFirst) second.checkPair(3.0) else first.checkPair(1.0)
        } finally {
            forgetLately()
        }
    }

    // With two owners per set, one extra owner puts at least three in a single set.
    private fun ownerGroups(): Collection<List<KeptEvaluations>> =
        List(2 * Int.SIZE_BITS + 1) { KeptEvaluations() }.groupBy { it.base }.values

    private fun KeptEvaluations.keepPair(value: Double): Pair<DoubleArray, DoubleArray> {
        val a = keeping(0.25, 0.75).also { it[Framed.POINT] = value }
        val b = keeping(0.5, 0.125).also { it[Framed.POINT] = value + 1.0 }
        return a to b
    }

    private fun KeptEvaluations.checkPair(value: Double, other: Double = value + 1.0) {
        assertEquals(value, assertNotNull(held(0.25, 0.75))[Framed.POINT])
        assertEquals(other, assertNotNull(held(0.5, 0.125))[Framed.POINT])
    }

    private fun KeptEvaluations.checkEmpty() {
        assertNull(held(0.25, 0.75))
        assertNull(held(0.5, 0.125))
        assertNull(held(0.0, 1.0))
    }

    @Test
    fun recentHashesOncePerLookupAndPreservesGenerationsAndWeights() {
        forgetLately()
        val cache = Recent<CountedKey, String>(kept = 8) { key, _ -> key.id.toLong() + 1L }
        val keys = List(12) { CountedKey(it) }
        keys.forEach { cache[it] = "v${it.id}" }

        // Keys 0..7 are in `last`, keys 8..11 are in `next`.
        val missing = CountedKey(999)
        assertNull(cache[missing])
        assertEquals(1, missing.hashes, "miss across both generations hashes the key once")

        // Hitting a key in `last` promotes it to `next` while still hashing only once.
        val promoted = CountedKey(2)
        assertEquals("v2", cache[promoted])
        assertEquals(1, promoted.hashes, "promotion from last to next hashes the key once")

        // Filling `next` rotates out old `last`, keeping promoted key 2 alive while evicting untouched key 0.
        for (i in 100 until 107) cache[CountedKey(i)] = "v$i"
        assertEquals("v2", cache[CountedKey(2)])
        assertNull(cache[CountedKey(0)])

        // Overwriting an existing key updates its value.
        val updated = CountedKey(105)
        cache[updated] = "updated"
        assertEquals("updated", cache[CountedKey(105)])

        // Weight tracking and forgetLately().
        assertTrue(cache.held() > 0L)
        assertTrue(knotsKeptLately() >= cache.held())
        forgetLately()
        assertEquals(0L, cache.held())
        assertNull(cache[CountedKey(105)])

        // Unweighed Recent reports 0L in O(1).
        val unweighed = Recent<Int, String>(kept = 4)
        unweighed[1] = "one"
        assertEquals("one", unweighed[1])
        assertEquals(0L, unweighed.held())
    }

    @Test
    fun multiStepBodyCheckScalesIndependentlyOfUnrelatedFaces() {
        fun measure(steps: Int): Pair<List<Long>, Double> {
            val start = shaft(steps)
            assertEquals(emptyList(), BodyCheck.findings(start))
            val bottom = start.faces.filter { it.surface is Plane }.minBy { it.bounds.center.y }.name
            val step1 = Shells.moveFace(start, bottom, 0.5).orThrow()
            val step2 = Shells.moveFace(step1, bottom, 0.5).orThrow()

            val facesBefore = CheckWork.faces
            val boundaryBefore = CheckWork.boundaryReads
            val foldsBefore = CheckWork.folds
            val shellsBefore = CheckWork.shells
            val readsBefore = FaceReads.faces

            val findings = BodyCheck.findingsSince(step2, listOf(start), Tolerance.DEFAULT)
            val work = listOf(
                CheckWork.faces - facesBefore,
                CheckWork.boundaryReads - boundaryBefore,
                CheckWork.folds - foldsBefore,
                CheckWork.shells - shellsBefore,
                FaceReads.faces - readsBefore,
            )
            assertEquals(emptyList(), findings, "two-step move must stay sound")
            assertEquals(emptyList(), BodyCheck.findings(step2), "whole check matches incremental check")
            return work to MassProperties.of(step2).volume
        }

        val (smallWork, smallVolume) = measure(steps = 3)
        val (largeWork, largeVolume) = measure(steps = 250)
        assertTrue(largeVolume > smallVolume)
        // CheckWork.faces, boundaryReads, folds, and shells depend only on the moved bottom faces (identical for 14 vs 1,002 faces).
        assertEquals(smallWork.take(4), largeWork.take(4), "incremental multi-step check work must not grow with unrelated faces")
        // RunFaces diff reads only changed runs, never the 1,000 unchanged faces.
        assertTrue(largeWork[4] < 200L, "expected O(log N) run reads on 1,002-face body, got ${largeWork[4]}")
    }

    @Test
    fun planarLoopsApartAndSimplifierPreserveExactBehavior() {
        val plate = Solids.box(Vec3(100.0, 100.0, 5.0), "p", Frame.WORLD).orThrow()
        var current = plate
        for (i in 0 until 6) {
            val hole = Solids.box(Vec3(4.0, 4.0, 10.0), "h$i", Frame(Vec3(10.0 + i * 14.0, 50.0, -2.0), Vec3.X, Vec3.Y)).orThrow()
            current = Booleans.subtract(current, hole).orThrow()
        }
        assertEquals(emptyList(), BodyCheck.findings(current), "perforated plate stays sound under loopTree check")

        // Clean box has no valence-2 vertices: Simplifier returns the same face list untouched.
        val block = Solids.box(Vec3(20.0, 20.0, 20.0), "b", Frame.WORLD).orThrow()
        assertSame(block.faces, Simplifier(Tolerance.DEFAULT).joinEdges(block.faces))

        // Splitting one straight edge at its midpoint creates a valence-2 vertex that Simplifier rejoins identically.
        val edge = block.edges.first { it.curve is Line }
        val midPos = edge.curve.point((edge.start + edge.end) / 2.0)
        val mid = Vertex(midPos)
        val half1 = Edge(edge.curve, edge.start, (edge.start + edge.end) / 2.0, edge.startVertex, mid)
        val half2 = Edge(edge.curve, (edge.start + edge.end) / 2.0, edge.end, mid, edge.endVertex)
        val splitFaces = block.faces.map { face ->
            val loops = face.loops.map { loop ->
                val coedges = loop.coedges.flatMap { use ->
                    when {
                        use.edge !== edge -> listOf(use)
                        use.forward -> listOf(Coedge(half1, true), Coedge(half2, true))
                        else -> listOf(Coedge(half2, false), Coedge(half1, false))
                    }
                }
                Loop(coedges)
            }
            Face(face.surface, face.forward, loops, face.name, face.origins)
        }
        val split = Body(splitFaces)
        assertEquals(block.edges.size + 1, split.edges.size)
        val rejoined = split.withSplitEdgesJoined(Tolerance.DEFAULT)
        assertEquals(block.edges.size, rejoined.edges.size)
        assertEquals(emptyList(), BodyCheck.findings(rejoined))
        assertEquals(MassProperties.of(block).volume, MassProperties.of(rejoined).volume, 1e-9)
    }
}
