package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.resizedApart
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Fillets that meet at a ball stay one chain where one of them runs on into a face of their radius that is no fillet:
 * that face alone was no part of the chain, and every fillet of it was read apart, the balls held by none.
 */
class ChainPastAStrangerTest {
    /** A block with the three edges at a corner rounded, a bent rod of their radius run on from the end of one. */
    private fun rodded(): Body {
        val block = box(40.0, 30.0, 20.0)
        val high = block.bounds.max
        val low = block.bounds.min
        val corner = Vec3(low.x, high.y, high.z)
        val edges = block.edges.filter { edge ->
            listOf(edge.startVertex, edge.endVertex).any { it.position.distanceTo(corner) < TOUCHING }
        }
        val rounded = Blends.fillet(block, edges, RADIUS, "f").orThrow()
        val end = Frame(Vec3(high.x, high.y - RADIUS, high.z - RADIUS), Vec3.Y, Vec3.Z)
        val section = Profile(ProfileLoop.Round(Vec2(0.0, 0.0), RADIUS))
        val rod = Solids.revolve(section, end, Axis2(Vec2(BEND, 0.0), Vec2(0.0, 1.0)), PI / 2, "rod").orThrow()
        return Booleans.union(rounded, rod).orThrow()
    }

    @Test
    fun filletsRunningOnIntoARodOfTheirRadiusStayOneChain() {
        val body = rodded()
        val ball = body.faces.single { it.surface is Sphere }.name
        val rod = body.faces.single { it.surface is Torus }.name
        val fillets = Rounds.withSwept(body)
        assertEquals(3, fillets.size, "the fillets read")
        assertTrue(fillets.all { ball in it.chain }, "the ball is of each fillet's chain")
        assertTrue(fillets.none { rod in it.chain }, "the rod is of none")
        assertEquals(1, fillets.map { it.chain }.distinct().size, "the fillets are one chain")
    }

    /** A block with two edges of its top rounded, meeting in a mitre. */
    private fun mitred(): Body {
        val block = box(40.0, 30.0, 20.0)
        val high = block.bounds.max
        val low = block.bounds.min
        val top = block.edges.filter { edge -> listOf(edge.startVertex, edge.endVertex).all { it.position.z > high.z - TOUCHING } }
        val edges = top.filter { edge -> abs(edge.midpoint.x - low.x) < TOUCHING || abs(edge.midpoint.y - low.y) < TOUCHING }
        return Blends.fillet(block, edges, RADIUS, "f").orThrow()
    }

    @Test
    fun aFilletIsResizedApartFromItsChain() {
        val body = mitred()
        assertEquals(1, Rounds.withSwept(body).map { it.chain }.distinct().size, "the fillets are one chain")
        val picked = body.faces.first { it.surface is Cylinder }.name
        val made = assertNotNull(Rounds.resizedApart(body, setOf(picked), WIDER, Tolerance.DEFAULT), "it is made")
        val radii = made.faces.mapNotNull { (it.surface as? Cylinder)?.radius }.sorted()
        assertEquals(listOf(RADIUS, WIDER), radii, "the radii")
    }

    @Test
    fun aCornersBallIsNotResizedApart() {
        val body = rodded()
        val ball = body.faces.single { it.surface is Sphere }.name
        assertNull(Rounds.resizedApart(body, setOf(ball), WIDER, Tolerance.DEFAULT), "the ball is no fillet of two sides")
    }

    private companion object {
        const val WIDER = 3.0
        const val RADIUS = 2.0
        const val BEND = 8.0
        const val TOUCHING = 1e-9
    }
}
