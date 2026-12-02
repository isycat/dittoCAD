package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val ROUND = 2.0
private const val SUNK = 1.12
private const val RADIUS = 1.0

/**
 * A block with a step under it: a ceiling, and a wall going down from it, meeting in a concave edge (Wabeco Plaque de
 * base, a fillet taken off and the round of that edge laid back). The step's far side goes down from the ceiling round a
 * concave round whose axis lies below the ceiling, so the ceiling cuts it and the edge ends on it, the round facing back
 * along the edge. The wall's edge with that round is an arc of its circle, and the circle runs on back past the edge's
 * end, over the ceiling and down again, where the contact of the edge's round on the wall crosses it a second time, far
 * along the edge. The round ends at the nearer crossing, on the arc itself.
 */
class RoundIntoACutRoundTest {
    private val top = sqrt(ROUND * ROUND - SUNK * SUNK)

    private val body = Booleans.subtract(
        box(40.0, 20.0, 20.0, Vec3(-20.0, -10.0, -10.0), "block"),
        Solids.extrude(
            Profile(
                ProfileLoop.Path(
                    Vec2(-25.0, 0.0),
                    listOf(
                        Segment.LineTo(Vec2(top, 0.0)),
                        Segment.ArcTo(Vec2(ROUND, -SUNK), Vec2(0.0, -SUNK), counterclockwise = false),
                        Segment.LineTo(Vec2(ROUND, -15.0)),
                        Segment.LineTo(Vec2(-25.0, -15.0)),
                        Segment.LineTo(Vec2(-25.0, 0.0)),
                    ),
                ),
            ),
            Frame(Vec3(0.0, 15.0, 0.0), Vec3.X, Vec3.Z),
            15.0,
            "step",
        ).orThrow(),
    ).orThrow()

    private val edge = body.edges.single { edge ->
        edge.curve is Line && abs(edge.midpoint.z) < 1e-9 && abs(edge.midpoint.y) < 1e-9
    }

    @Test
    fun theRoundEndsWhereItsContactFirstCrossesTheCutRound() {
        val filleted = Blends.fillet(body, listOf(edge), RADIUS, "round").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted), "a sound solid")
        val round = filleted.faces.filter { it.name.value.startsWith("round") }
        val points = round.flatMap { face -> face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position, it.midpoint) } }
        assertTrue(points.all { it.x <= ROUND + 1e-7 }, "the round stops at the cut round: $points")
        assertTrue(points.any { it.x > top }, "the round runs on to the cut round past the ceiling's end: $points")
        // A concave round adds (1 - π/4)r² a unit length, along the edge give or take its end on the cut round.
        val added = filleted.properties.volume - body.properties.volume
        val perLength = (1 - PI / 4) * RADIUS * RADIUS
        assertTrue(added > perLength * (20.0 + top - RADIUS) && added < perLength * (20.0 + ROUND), "the round adds $added")
    }
}
