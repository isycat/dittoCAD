package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A chamfer round a circle where one of its faces is a ring narrower than the chamfer: the chamfer runs on past the
 * ring, taking away at a ridge and filling in at a valley, and stops at the face past the ring
 * where it would run into the solid there (a cut) or out of it (a fill). Every section through the axis is the same polygon, so the
 * volume is that polygon's area times the way its centroid goes round.
 */
class RingPastChamferTest {
    /** The solid turned whole about Y from [outline], drawn in X (the radius) and Y (the height). */
    private fun turned(outline: List<Vec2>): Body {
        val path = ProfileLoop.Path(outline.first(), outline.drop(1).plus(outline.first()).map { Segment.LineTo(it) })
        return Solids.revolve(Profile(path), Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "t").orThrow()
    }

    /** What [polygon], drawn in radius and height, sweeps turned a whole turn about the axis. */
    private fun turnedVolume(polygon: List<Vec2>): Double = polygon.indices.sumOf { i ->
        val (a, b) = polygon[i] to polygon[(i + 1) % polygon.size]
        // Pappus: the area's first moment about the axis, from each side's share of the shoelace.
        (a.x * b.y - b.x * a.y) * (a.x + b.x) / 6.0
    }.let { abs(it) * 2 * PI }

    /** The one circle of [body] of [radius] at [height] on the axis. */
    private fun ring(body: Body, radius: Double, height: Double) = body.edges.single { edge ->
        (edge.curve as? Circle)?.let { abs(it.radius - radius) <= 1e-9 && abs(it.frame.origin.y - height) <= 1e-9 } == true
    }

    @Test
    fun aChamferOfABossRimTallerThanTheBossCutsIntoTheFaceBelow() {
        // A disc 10 in radius and 10 high with a boss of radius 5 standing 0.2 on it; its top rim chamfered 0.5.
        val (boss, rise, distance) = Triple(5.0, 0.2, 0.5)
        val body = turned(
            listOf(
                Vec2(0.0, 0.0),
                Vec2(10.0, 0.0),
                Vec2(10.0, 10.0),
                Vec2(boss, 10.0),
                Vec2(boss, 10.0 + rise),
                Vec2(
                    0.0,
                    10.0 + rise,
                ),
            ),
        )
        val chamfered = Blends.chamfer(body, listOf(ring(body, boss, 10.0 + rise)), distance, "c").orThrow()
        // The corner down to the disc's top, where the chamfer's line r + y = 14.7 meets it: the disc is not cut.
        val top = 10.0 + rise
        val corner = listOf(Vec2(boss, top), Vec2(boss - distance, top), Vec2(boss - distance + rise, 10.0), Vec2(boss, 10.0))
        assertNear(checkedProperties(body).volume - turnedVolume(corner), checkedProperties(chamfered).volume, 1e-9)
        assertTrue(chamfered.faces.any { it.name.value.startsWith("c[") }, "the chamfer's face is named as a chamfer's")
    }

    @Test
    fun aChamferInACountersinkBelowAShortBoreFillsUpToTheTopFace() {
        // A plate 10 high, holed 1.5 through, countersunk at 45 degrees up to 3 at 9.8, then bored 3 to the top.
        val (bore, step, distance) = Triple(3.0, 9.8, 0.5)
        val sunk = step - (bore - 1.5)
        val body = turned(listOf(Vec2(1.5, 0.0), Vec2(10.0, 0.0), Vec2(10.0, 10.0), Vec2(bore, 10.0), Vec2(bore, step), Vec2(1.5, sunk)))
        val chamfered = Blends.chamfer(body, listOf(ring(body, bore, step)), distance, "c").orThrow()
        // The fill runs the distance down the countersink and up the bore past the top, and stops at the top face.
        val down = distance / sqrt(2.0)
        val onSink = Vec2(bore - down, step - down)
        val pastTop = Vec2(bore, step + distance)
        val share = (10.0 - onSink.y) / (pastTop.y - onSink.y)
        val fill = listOf(Vec2(bore, step), Vec2(bore, 10.0), onSink + (pastTop - onSink) * share, onSink)
        assertNear(checkedProperties(body).volume + turnedVolume(fill), checkedProperties(chamfered).volume, 1e-9)
    }
}
