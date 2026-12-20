package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.JunctionScope
import dittocad.kernel.construct.Reimprint
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class JunctionScopeTest {
    private val fit = Tolerance.DEFAULT
    private val blank = box(4.0, 3.0, 2.0)
    private val top = blank.faces.single { it.normalAt(it.edges.first().midpoint).z > 0.5 }
    private val moved = (top.surface as Plane).let { Plane(it.frame.copy(origin = it.frame.origin + Vec3.Z * 0.5)) }

    private fun signature(face: Face) = face.name to face.edges.map { it.midpoint }

    private fun compare(count: Int): Pair<Int, Int> {
        val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "far$it").faces }
        val body = Body(blank.faces + others)
        val all = JunctionScope(
            body,
            at = { v -> body.faces.filter { f -> f.edges.any { it.startVertex === v || it.endVertex === v } } },
            crossing = { box -> body.faces.filter { it.bounds.overlaps(box) } },
        )
        val indexed = JunctionScope(body)
        var atCorners = 0
        var inBoxes = 0
        val counted = JunctionScope(
            body,
            at = { v -> indexed.touching(listOf(v)).toList().also { atCorners += it.size } },
            crossing = { box -> indexed.crossing(box).also { inBoxes += it.size } },
        )
        fun raised(scope: JunctionScope) = assertNotNull(Reimprint(body, mapOf(top to moved), fit, scope = scope).result())
        val result = raised(counted)
        assertEquals(raised(all).faces.map(::signature), result.faces.map(::signature))
        assertEquals(emptyList(), BodyCheck.findingsSince(result, listOf(body), fit))
        assertSame(others.last(), result.faceCalled(others.last().name))
        assertNear(30.0 + count, result.properties.volume, fit.linear)
        assertTrue(atCorners > 0 && inBoxes > 0)
        return atCorners to inBoxes
    }

    @Test
    fun onlyFacesAtTheJunctionAndInItsReachAreAsked() {
        assertEquals(compare(10), compare(1000))
    }
}
