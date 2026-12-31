package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TurnedContactTest {
    private val turn = Transform.rotation(Vec3(3.0, 1.0, 2.0), 0.7, Vec3(1.0, 2.0, 0.5).normalized())
    private val plate = box(40.0, 30.0, 20.0)
    private val rib = Booleans.union(plate, box(3.0, 30.0, 10.0, Vec3(18.0, 0.0, 20.0), "rib")).orThrow()
    private val foot = Vec3(18.0, 15.0, 20.0)
    private val back = Vec3(18.0, 30.0, 25.0)

    private fun Body.at(vararg points: Vec3) = points.map { p -> edges.single { it.midpoint.distanceTo(p) < 1e-8 } }

    private fun Body.side(name: String) = Blends.sharp(this, faces.single { it.name.value == name }.edges)

    private fun bevel(body: Body, edges: List<Edge>) = Blends.chamfer(body, edges, 3.0, "bevel", chain = false).orThrow()

    private fun bothWays(body: Body, edges: List<Edge>, make: (Body, List<Edge>) -> Body = ::bevel): Double {
        val turned = body.transformed(turn)
        val straight = make(body, edges)
        val tilted = make(turned, edges.map { turned.edges[body.edges.indexOf(it)] })
        assertEquals(straight.faces.size, tilted.faces.size)
        assertEquals(straight.edges.size, tilted.edges.size)
        val change = checkedProperties(straight).volume - body.properties.volume
        assertNear(change, checkedProperties(tilted).volume - turned.properties.volume)
        return change
    }

    @Test
    fun aBevelReachesTheFlatBeyondBothRoundedEnds() {
        val post = Booleans.union(plate, box(14.0, 12.0, 10.0, Vec3(12.0, 9.0, 20.0), "post")).orThrow()
        val rounded = Blends.fillet(post, post.edges.filter { it.midpoint.z == 25.0 }, 1.0, "round").orThrow()
        // The two ends together add the integral of (4 - sqrt(1 - x²))² from zero to one.
        val expected = 12 * 4.5 + 16 + 2.0 / 3 - 2 * PI
        listOf(9.0, 21.0).forEach { y ->
            assertNear(expected, bothWays(rounded, rounded.at(Vec3(19.0, y, 20.0))))
        }
        listOf("post.side0", "post.side2").forEach { bothWays(rounded, rounded.side(it)) }
    }

    private val facet = 27.0 * (5 * sqrt(2.0) - 6) / 6

    @Test
    fun aBevelAcrossTheDepthOfAGrooveKeepsItsEndFacet() {
        val groove = Booleans.subtract(plate, box(5.0, 50.0, 12.0, Vec3(17.0, -10.0, 17.0), "slot")).orThrow()
        val front = Vec3(19.5, 0.0, 17.0)
        val right = Vec3(22.0, 15.0, 17.0)
        val left = Vec3(17.0, 15.0, 17.0)
        listOf(front to left, front to right, Vec3(19.5, 30.0, 17.0) to right).forEach { (end, floor) ->
            assertNear(25 * 4.5 + facet, bothWays(groove, groove.at(end, floor)))
        }
    }

    @Test
    fun anUprightBlendedAcrossTheWidthOfARibMeetsItsFoot() {
        val front = Vec3(18.0, 0.0, 25.0)
        val opposite = Vec3(21.0, 15.0, 20.0) to Vec3(21.0, 30.0, 25.0)
        val pairs = listOf(foot to front, foot to back, opposite).map { (base, end) -> rib.at(base, end) }
        val sides = listOf("rib.side1", "rib.side3").map { rib.side(it) }
        (pairs + sides).forEach { edges ->
            val change = bothWays(rib, edges)
            if (edges.size == 2) assertNear(20 * 4.5 + facet, change)
            bothWays(rib, edges) { body, picked -> Blends.fillet(body, picked, 3.0, "round", chain = false).orThrow() }
        }
        bothWays(rib, rib.at(foot, back, Vec3(9.0, 30.0, 20.0)))
    }

    @Test
    fun theContactChecksTheSameBoundaryWithOtherSolidsNearby() {
        val picked = rib.at(foot, back)
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (50.0 + 2.0 * it), "far$it").faces }
            val stock = Body(rib.faces + boxes)
            forgetLately()
            val before = BlendWork.pairs
            val made = bevel(stock, picked)
            val checks = BlendWork.pairs - before
            assertTrue(checks > 0)
            assertNear(20 * 4.5 + facet, MassProperties.taken(made, stock, rib.bounds))
            checks
        }
        assertEquals(counts.first(), counts.last())
    }
}
