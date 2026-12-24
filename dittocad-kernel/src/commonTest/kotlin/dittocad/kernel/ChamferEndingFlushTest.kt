package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A chamfer along the edge between two rounds at a plate's rim, where its side turns inwards: both rounds run on smoothly
 * into the plate's top, so the chamfer ends flush in it, and at its other end it narrows beside the upright inside edge.
 */
class ChamferEndingFlushTest {
    /** [sharp], both stretches of the side that turns inwards rounded into its top. */
    private fun plate(): Body = sharp().let { Blends.fillet(it, rims(it, HIGH), ROUND, "rim").orThrow() }

    private fun bothRimsRound(): Body = sharp().let { Blends.fillet(it, rims(it, HIGH) + rims(it, 0.0), ROUND, "rim").orThrow() }

    /** The edge down the middle of the side, where it turns inwards. */
    private fun upright(body: Body): Edge = body.edges.single { it.midpoint.distanceTo(Vec3(0.0, 0.0, HIGH / 2)) < CLOSE }

    /** A plate whose side turns inwards by [TURN] halfway along. */
    private fun sharp(): Body {
        val outline = listOf(
            Vec2(0.0, 0.0),
            Vec2(LONG * cos(TURN), -LONG * sin(TURN)),
            Vec2(LONG * cos(TURN), WIDE),
            Vec2(-LONG, WIDE),
            Vec2(-LONG, 0.0),
        )
        return Solids.extrude(Profile.polygon(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), HIGH, "plate").orThrow()
    }

    /** The two edges of [plate] at height [z] that meet where its side turns. */
    private fun rims(plate: Body, z: Double): List<Edge> = plate.edges.filter { edge ->
        val ends = listOf(edge.startVertex, edge.endVertex).map { it.position }
        ends.all { abs(it.z - z) < CLOSE } && ends.any { it.distanceTo(Vec3(0.0, 0.0, z)) < CLOSE }
    }

    private fun Body.top(): Face = faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 1.0 - CLOSE }

    /** How far the ends of [rim] lie from the point of [edge] whose section they lie in: there [edge] runs square to the way to both. */
    private fun distances(edge: Edge, rim: Edge): List<Double> {
        val ends = listOf(rim.startVertex.position, rim.endVertex.position)
        var (low, high) = edge.start to edge.end
        val ahead = { t: Double -> (ends[0] - edge.curve.point(t)) dot edge.curve.derivative(t) }
        val rising = ahead(low) < ahead(high)
        repeat(HALVINGS) {
            val half = (low + high) / 2
            if ((ahead(half) < 0.0) == rising) low = half else high = half
        }
        return ends.map { it.distanceTo(edge.curve.point(low)) }
    }

    @Test
    fun aChamferBetweenTwoRoundsEndsFlushInTheFaceTheyRunInto() {
        val body = plate()
        val between = body.edges.filter { it.curve is Ellipse }.minBy { it.midpoint.distanceTo(Vec3(0.0, 0.0, HIGH)) }
        val made = Blends.chamfer(body, listOf(between), SIZE, "chamfer").orThrow()
        assertTrue(BodyCheck.findings(made).isEmpty())
        assertTrue(
            made.faces.none { face ->
                face.name.value.startsWith("chamfer.") && face.surface is Plane
            },
            "no wall is left across an end",
        )
        val added = made.properties.volume - body.properties.volume
        assertTrue(added > 0.0 && added < SIZE * SIZE / 2 * sin(TURN) * (ROUND * PI / 2 + 2 * SIZE), "added $added")
        val rim = made.top().edges.single { edge -> made.facesOn(edge).any { it.name.value.startsWith("chamfer.") } }
        distances(between, rim).forEach { assertEquals(SIZE, it, CLOSE) }
    }

    @Test
    fun aRunBetweenRoundsAtBothEndsIsFilledAsOneSolidAndEndsFlushAtBoth() {
        val body = bothRimsRound()
        val run = Blends.tangentEdges(body, listOf(upright(body)))
        assertEquals(3, run.size)
        val made = Blends.chamfer(body, run, SIZE, "chamfer").orThrow()
        assertTrue(BodyCheck.findings(made).isEmpty())
        val bevels = made.faces.filter { it.name.value.startsWith("chamfer.") }
        assertEquals(3, bevels.size)
        // The upright's own share, between the rounds, with a bevel at each end that turns into the rounds.
        val section = SIZE * SIZE / 2 * sin(TURN)
        val added = made.properties.volume - body.properties.volume
        assertTrue(added > section * (HIGH - 2 * ROUND) && added < section * (HIGH - 2 * ROUND + PI * ROUND), "added $added")
    }

    @Test
    fun aBlockBesideTheFlushEndCutsTheFillShort() {
        val block = Solids.box(Vec3(2.0, 2.0, 3.0), "block", Frame(Vec3(-2.0 - NARROW, -1.0, HIGH - 2.0), Vec3.X, Vec3.Y)).orThrow()
        val body = Booleans.union(bothRimsRound(), block).orThrow()
        val run = Blends.tangentEdges(body, listOf(upright(body)))
        val made = Blends.chamfer(body, run, SIZE, "chamfer").orThrow()
        assertTrue(BodyCheck.findings(made).isEmpty())
        val whole = bothRimsRound()
        val free = Blends.chamfer(whole, Blends.tangentEdges(whole, listOf(upright(whole))), SIZE, "chamfer").orThrow()
        val (added, open) = made.properties.volume - body.properties.volume to free.properties.volume - whole.properties.volume
        assertTrue(added > open / 2 && added < open - CLOSE, "added $added of $open")
    }

    private companion object {
        const val LONG = 8.0
        const val WIDE = 6.0
        const val HIGH = 5.0
        const val ROUND = 0.3
        const val SIZE = 0.5
        const val TURN = PI / 6
        const val NARROW = 0.2
        const val CLOSE = 1e-6
        const val HALVINGS = 60
    }
}
