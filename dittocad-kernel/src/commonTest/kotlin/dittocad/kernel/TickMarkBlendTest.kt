package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The kernel comparison's Wabeco "Anneau gradué" (report 405): a ring's tick marks, each a pocket in its round wall under
 * a ceiling, its sides 0.054 mm wide at 45° and a 0.3 mm round at the back, and one inside edge between a side and the
 * ceiling filleted or chamfered, wider than the side. The blend fills the corner and runs on past the side, into the
 * open: what it adds stops at the ring's wall, as the pocket's own does. At the edge's inner end the side runs on into
 * the back's round without a crease; the blend runs on into it and is cut off by it, and one wider than the round by the
 * pocket's other side past it too.
 */
class TickMarkBlendTest {
    /** A ring of radius 15 and 10 high, with a tick pocket in its wall from 0.46 up to 2.6, and its neighbours either side. */
    private fun ring(): Body {
        val disc = cylinder(RADIUS, 10.0, name = "ring")
        val back = Vec2(0.0, 15.172192357516781)
        val (side, deep) = listOf(Vec2(0.24998842608667585, 14.997916714891527), Vec2(0.21213203435596367, 14.960060323160816))
        val outside = 0.15
        val tick = Profile(
            ProfileLoop.Path(
                side,
                listOf(
                    Segment.LineTo(deep),
                    Segment.ArcTo(Vec2(-deep.x, deep.y), back, false),
                    Segment.LineTo(Vec2(-side.x, side.y)),
                    Segment.LineTo(Vec2(-side.x - outside, side.y + outside)),
                    Segment.LineTo(Vec2(side.x + outside, side.y + outside)),
                    Segment.LineTo(side),
                ),
            ),
        )
        return listOf(-1, 0, 1).fold(disc) { body, k ->
            val turn = k * 2 * PI / TICKS
            val frame = Frame(Vec3(0.0, 0.0, FLOOR), Vec3(cos(turn), sin(turn), 0.0), Vec3(-sin(turn), cos(turn), 0.0))
            Booleans.subtract(body, Solids.extrude(tick, frame, CEILING - FLOOR, "tick$k").orThrow()).orThrow()
        }
    }

    /** The middle pocket's inside edge between its side towards +x and its ceiling. */
    private fun notchTop(body: Body) = body.edges.filter { edge ->
        edge.curve is Line && abs(edge.midpoint.z - CEILING) < 1e-9 && edge.midpoint.x in 0.2..0.26
    }.also { assertEquals(1, it.size, "one edge between the side and the ceiling") }

    @Test
    fun aBlendWiderThanTheBacksRoundRunsOnIntoItAndIsCutOffByItAndTheSidePastIt() {
        val body = ring()
        val before = checkedProperties(body).volume
        // It covers all of the pocket's ceiling, which reaches 0.354 from the side.
        // Past the round's quarter turn the pocket's other side lies square to the edge, the round's radius past its end.
        blendsFill(body, before, WIDE, setOf("[$CORNER]"), gone = setOf("tick0.top")) { s ->
            if (s <
                BACK
            ) {
                -sqrt(BACK * BACK - (s - BACK) * (s - BACK))
            } else {
                -BACK
            }
        }
    }

    @Test
    fun aBlendNarrowerThanTheBacksRoundRunsOnIntoItAndIsCutOffByIt() {
        val body = ring()
        val before = checkedProperties(body).volume
        // Each line of the section runs back past the edge's inner end to the round.
        NARROW.forEach { size -> blendsFill(body, before, size, setOf("[$CORNER]")) { s -> -sqrt(BACK * BACK - (s - BACK) * (s - BACK)) } }
    }

    /**
     * A fillet and a chamfer of [size] on the middle pocket's edge each add what lies under them in the pocket, each line
     * of the section from [start] along the edge, make the faces named [made] after the blend's kind, and leave none of
     * the pocket's faces [gone].
     */
    private fun blendsFill(
        body: Body,
        before: Double,
        size: Double,
        made: Set<String>,
        gone: Set<String> = emptySet(),
        start: (Double) -> Double,
    ) {
        val blends = listOf(
            Triple("f", Blends.fillet(body, notchTop(body), size, "f")) { s: Double -> size - sqrt(size * size - (size - s) * (size - s)) },
            Triple("c", Blends.chamfer(body, notchTop(body), size, "c")) { s: Double -> size - s },
        )
        blends.forEach { (kind, blend, height) ->
            val blended = blend.orThrow()
            val added = checkedProperties(blended).volume - before
            val under = filled(size, start, height)
            assertEquals(under, added, under * 1e-6, "the $kind of $size adds what lies under it in the pocket")
            // What it adds at the walls lies on the walls' faces.
            val names = blended.faces.map { it.name.value }.toSet()
            assertEquals(body.faces.map { it.name.value }.toSet() - gone + made.map { kind + it }, names, "the $kind of $size")
        }
    }

    /**
     * What a blend of [size] whose section stands [height] under the ceiling at [s] from the side fills of the middle
     * pocket: along each line of the section, parallel to the edge, from [start] along it from the edge's inner end out to
     * the ring's wall.
     */
    private fun filled(size: Double, start: (Double) -> Double, height: (Double) -> Double): Double {
        val deep = Vec3(0.21213203435596367, 14.960060323160816, 0.0)
        val along = (Vec3(0.24998842608667585, 14.997916714891527, 0.0) - deep).normalized()
        val across = Vec3(-along.y, along.x, 0.0)
        val reach = { s: Double ->
            val from = deep + across * s
            val b = from dot along
            val c = (from dot from) - RADIUS * RADIUS
            if (b * b - c < 0.0) 0.0 else max(0.0, -b + sqrt(b * b - c) - start(s))
        }
        val steps = 200_000
        val step = size / steps
        return (0..steps).sumOf { i ->
            val weight = when {
                i == 0 || i == steps -> 1.0
                i % 2 == 1 -> 4.0
                else -> 2.0
            }
            val s = i * step
            weight * height(s) * reach(s)
        } * step / 3
    }

    private companion object {
        const val RADIUS = 15.0
        const val FLOOR = 0.4615642521967115
        const val CEILING = 2.6
        const val TICKS = 100

        /** The faces either side of the middle pocket's edge. */
        const val CORNER = "tick0.side5|tick0.top"

        /** The radius of the round at the pocket's back. */
        const val BACK = 0.3

        /** A blend's radius or distance nine times the side's width, wider than the round. */
        const val WIDE = 0.5

        /** Radii or distances narrower than the round, the narrowest about the side's width. */
        val NARROW = listOf(0.05, 0.1, 0.2, 0.25)
    }
}
