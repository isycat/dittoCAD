package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val HIGH = 10.0
private const val NEAR = 1e-9
private const val ON = 1e-6
private const val MESHED = 0.01
private const val SAMPLES = 6
private const val TOO_SHORT = "are too short for rounds that run into each other across it"

/**
 * Fillets on both chains of edges round the shoulder of a boss with rounded corners that stands unevenly on its base:
 * the shoulder is 1 mm, 2 mm, 1.5 mm and 0.8 mm wide along its four sides, and the corners of base and boss turn about
 * different axes, so its width changes round each. Wherever the rounds have no room side by side the convex chain's
 * round is laid on the concave chain's, as across a step of one width at each place; where they have room each is
 * the ordinary round, and the shoulder is left between them there.
 *
 * It was refused: as not built yet, or by the ordinary rounds for want of room.
 */
class RoundsAcrossAnUnevenRingTest {
    private fun upright(body: Body) = body.edges.filter { abs(it.startVertex.position.z - it.endVertex.position.z) > 1.0 }

    private val boss: Body = Booleans.union(
        box(30.0, 20.0, HIGH, Vec3(0.0, 0.0, 0.0), "base").let { Blends.fillet(it, upright(it), 4.0, "outside").orThrow() },
        box(27.0, 17.7, HIGH, Vec3(1.0, 1.5, HIGH), "boss").let { Blends.fillet(it, upright(it), 2.5, "inside").orThrow() },
    ).orThrow()

    private fun ofBase(face: Face): Boolean = face.name.value.startsWith("base.side") || face.name.value.startsWith("outside")

    /** The shoulder's edges: the chain round the base, then the chain round the boss's foot. */
    private val chains: Pair<List<Edge>, List<Edge>> = boss.edges
        .filter { edge -> listOf(edge.startVertex.position, edge.endVertex.position, edge.midpoint).all { abs(it.z - HIGH) < NEAR } }
        .partition { edge -> boss.facesOn(edge).any(::ofBase) }

    private fun made(round: Double, fill: Double): Outcome<Body> =
        Blends.filletEach(boss, chains.first.associateWith { round } + chains.second.associateWith { fill }, "fillet")

    private fun meshVolume(body: Body): Double = Tessellator().mesh(body).orThrow().faces.sumOf { face ->
        (face.triangles.indices step 3).sumOf { t ->
            val (p, q, w) = (0..2).map { face.positions[face.triangles[t + it]] }
            (p dot (q cross w)) / 6
        }
    }

    /** How far [centre] lies from the middle of the round on [face], a straight round's axis or a corner round's circle. */
    private fun fromMiddle(face: Face, centre: Vec3): Double = when (val round = face.surface) {
        is Cylinder -> centre.distanceTo(round.frame.origin + round.frame.z * ((centre - round.frame.origin) dot round.frame.z))
        is Torus -> hypot(round.frame.offAxis(centre) - round.major, (centre - round.frame.origin) dot round.frame.z)
        else -> error("a concave edge's round on a ${round::class.simpleName}")
    }

    @Test
    fun theShoulderHasEightEdgesEitherSide() = assertEquals(8 to 8, chains.first.size to chains.second.size)

    /** Rounds of [round] and [fill] laid round the shoulder: run together all round it, or with some of it [left] between them. */
    private fun assertLaid(round: Double, fill: Double, left: Boolean) {
        val said = "$round and $fill"
        val body = made(round, fill).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(body), "$said: a sound solid")
        assertEquals(
            left,
            body.faces.any {
                it.name.value.startsWith("base.top")
            },
            "$said: the shoulder left only where the rounds have room",
        )
        val rounds = body.faces.filter { it.name.value.startsWith("fillet") }
        assertTrue(rounds.none { it.surface is Plane }, "$said: no face of a groove")
        val (laid, others) = rounds.partition { it.surface is Pipe }
        assertEquals(8, others.count { "boss" in it.name.value }, "$said: the ordinary round of each concave edge")
        // Where the rounds turn from side by side to run together their contacts cross within the model's resolution.
        val smooth = if (left) 2 * Tolerance.DEFAULT.linear / minOf(round, fill) else NEAR
        body.edges.filter { edge -> body.facesOn(edge).any { it in rounds } }.forEach { edge ->
            val (a, b) = body.facesOn(edge)
            val at = edge.curve.point((edge.start + edge.end) / 2)
            assertTrue((a.normalAt(at) cross b.normalAt(at)).length < smooth, "$said: smooth from ${a.name} to ${b.name}")
        }
        // Each ball of the convex chain's round that is laid on the concave chain's touches a face of the base and a round of that chain.
        val walls = body.faces.filter(::ofBase)
        laid.forEach { face ->
            val pipe = face.surface as Pipe
            val points = face.edges.flatMap { edge ->
                (0..SAMPLES).map { edge.curve.point(edge.start + (edge.end - edge.start) * it / SAMPLES) }
            }
            points.forEach { p ->
                val centre = pipe.spine.point(pipe.spine.parameter(p))
                assertTrue(walls.minOf { abs(abs(it.surface.signedDistance(centre)) - round) } < ON, "$said: ${face.name} touches the base")
                assertTrue(
                    others.minOf {
                        abs(fromMiddle(it, centre) - (round + fill))
                    } < ON,
                    "$said: ${face.name} touches the other round",
                )
            }
        }
        assertTrue(abs(meshVolume(body) / body.properties.volume - 1) < MESHED, "$said: its mesh faces outward all over")
    }

    @Test
    fun roundsWithNoRoomSideBySideAnywhereRunIntoEachOtherAllRound() {
        // The shoulder is nowhere wider than 2 mm: the two radii together are that or more in each.
        listOf(1.0 to 1.0, 1.05 to 1.05, 1.5 to 1.5, 2.0 to 2.0, 1.8 to 0.6, 0.7 to 1.6, 3.0 to 1.2).forEach { (round, fill) ->
            assertLaid(round, fill, left = false)
        }
    }

    @Test
    fun roundsWithRoomSideBySideAlongSomeOfTheShoulderRunTogetherAlongTheRest() {
        // The shoulder is 0.8 mm wide at its narrowest: from there the rounds run together along more of it as they grow.
        listOf(0.4 to 0.4, 0.5 to 0.5, 0.75 to 0.75, 0.9 to 0.9, 1.2 to 0.3, 0.2 to 0.9).forEach { (round, fill) ->
            assertLaid(round, fill, left = true)
        }
    }

    @Test
    fun roundsWithRoomSideBySideAllRoundAreTheOrdinaryOnes() {
        val body = made(0.3, 0.3).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(body), "a sound solid")
        assertEquals(16, body.faces.count { it.name.value.startsWith("fillet") }, "a round to each edge")
    }

    @Test
    fun aRoundWiderThanTheShoulderAllRoundIsHeldByItsRim() {
        // The shoulder is nowhere wider than 2 mm: the inner round's ball passes through its rim, straight side and corner by turns.
        listOf(1.5 to 2.2, 2.2 to 2.2, 1.0 to 3.0, 3.0 to 3.0, 2.0 to 5.0).forEach { (round, fill) ->
            val said = "$round and $fill"
            val body = made(round, fill).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(body), "$said: a sound solid")
            assertTrue(body.faces.none { it.name.value.startsWith("base.top") }, "$said: nothing of the shoulder is left")
            val rounds = body.faces.filter { it.name.value.startsWith("fillet") }
            body.edges.filter { edge -> body.facesOn(edge).any { it in rounds } }.forEach { edge ->
                val (a, b) = body.facesOn(edge)
                val at = edge.midpoint
                assertTrue((a.normalAt(at) cross b.normalAt(at)).length < ON, "$said: smooth from ${a.name} to ${b.name}")
            }
            val held = rounds.filter { ("boss" in it.name.value || "inside" in it.name.value) && it.surface is Pipe }
            assertTrue(held.isNotEmpty(), "$said: the inner round swept along the rim")
            held.forEach { face ->
                val pipe = face.surface as Pipe
                face.edges.map { pipe.spine.point(pipe.spine.parameter(it.midpoint)) }.forEach { centre ->
                    assertEquals(fill, chains.first.minOf { it.distanceTo(centre) }, ON, "$said: the ball passes through the rim")
                }
            }
            assertTrue(abs(meshVolume(body) / body.properties.volume - 1) < MESHED, "$said: its mesh faces outward all over")
        }
    }

    @Test
    fun aRoundTooLargeForTheBasesCornersIsRefused() {
        // The base's corners turn at 4 mm.
        val made = made(3.5, 1.5)
        assertTrue((made as Outcome.Failed).failure.message.endsWith(TOO_SHORT), made.failure.message)
    }
}
