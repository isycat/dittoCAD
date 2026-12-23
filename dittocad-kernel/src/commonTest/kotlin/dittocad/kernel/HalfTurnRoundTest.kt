package dittocad.kernel

import dittocad.kernel.blend.Section
import dittocad.kernel.blend.SectionCut
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

private const val ROUND = 0.5
private const val RADIUS = 3.0
private const val LONG = 8.0
private const val HIGH = 4.0

/**
 * A boss whose outline is straight edges run smoothly into an arc of half a turn or more: a slot's shape, two half
 * turns between two straight edges, and a drop's, two thirds of a turn between two edges that meet at a point. The
 * top edge rounded as a cut takes, round each arc, the round's section turned through the arc's own part of the turn:
 * for half a turn that part is one side of the plane through the arc's ends, past it what lies beyond either end.
 */
class HalfTurnRoundTest {
    private val section = ROUND * ROUND * (1 - PI / 4)

    /** How far in from the edge the section's centre lies. */
    private val inward = ROUND * (10 - 3 * PI) / (12 - 3 * PI)

    private fun boss(outline: ProfileLoop.Path): Body =
        Solids.extrude(Profile(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), HIGH, "boss").orThrow()

    private fun roundedTop(body: Body): Body {
        val top = body.edges.filter { abs(it.midpoint.z - HIGH) < 1e-9 && abs(it.startVertex.position.z - HIGH) < 1e-9 }
        val cut = assertNotNull(SectionCut.of(body, top, Section.Round(ROUND), "round", Tolerance.DEFAULT)).result()
        assertEquals(emptyList(), BodyCheck.findingsSince(cut, listOf(body), Tolerance.DEFAULT).map { it.message })
        return cut
    }

    @Test
    fun aSlotsTopIsRoundedRoundItsTwoHalfTurns() {
        val slot = boss(
            ProfileLoop.Path(
                Vec2(-LONG / 2, -RADIUS),
                listOf(
                    Segment.LineTo(Vec2(LONG / 2, -RADIUS)),
                    Segment.ArcTo(Vec2(LONG / 2, RADIUS), Vec2(LONG / 2, 0.0), true),
                    Segment.LineTo(Vec2(-LONG / 2, RADIUS)),
                    Segment.ArcTo(Vec2(-LONG / 2, -RADIUS), Vec2(-LONG / 2, 0.0), true),
                ),
            ),
        )
        val arcs = slot.edges.filter { it.curve is Circle && abs(it.midpoint.z - HIGH) < 1e-9 }
        assertEquals(listOf(PI, PI), arcs.map { it.end - it.start }, "two arcs of half a turn")
        val taken = slot.properties.volume - roundedTop(slot).properties.volume
        assertEquals(section * (2 * LONG + 2 * PI * (RADIUS - inward)), taken, 1e-7, "the section along both edges and round both arcs")
    }

    @Test
    fun aDropsTopIsRoundedRoundItsArcPastHalfATurn() {
        // The point lies two radii from the centre: the edges leave the circle a sixth of a turn either side of it.
        val leaves = Vec2(RADIUS / 2, RADIUS * sqrt(3.0) / 2)
        val drop = boss(
            ProfileLoop.Path(
                Vec2(2 * RADIUS, 0.0),
                listOf(
                    Segment.LineTo(leaves),
                    Segment.ArcTo(Vec2(leaves.x, -leaves.y), Vec2(0.0, 0.0), true),
                    Segment.LineTo(Vec2(2 * RADIUS, 0.0)),
                ),
            ),
        )
        val taken = drop.properties.volume - roundedTop(drop).properties.volume
        // Each straight edge's round ends at the mitre over the point, a sixth of a turn between the edges: shorter by
        // the centre's inset over the tangent of half that.
        val straight = RADIUS * sqrt(3.0) - inward * sqrt(3.0)
        val length = 2 * straight + 4 * PI / 3 * (RADIUS - inward)
        assertEquals(section * length, taken, 1e-7, "the section along both edges and round the arc")
    }
}
