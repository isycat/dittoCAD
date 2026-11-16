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
 * ceiling filleted or chamfered half a millimetre, nine times wider than the side. The blend fills the corner and runs
 * on past the side, into the open: what it adds stops at the ring's wall, as the pocket's own does.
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
    fun aBlendWiderThanATickMarksSideFillsTheCornerToTheWall() {
        val body = ring()
        val before = checkedProperties(body).volume
        val made = listOf(
            Blends.fillet(body, notchTop(body), SIZE, "f") to filled { s -> SIZE - sqrt(SIZE * SIZE - (SIZE - s) * (SIZE - s)) },
            Blends.chamfer(body, notchTop(body), SIZE, "c") to filled { s -> SIZE - s },
        )
        made.zip(listOf("f", "c")).forEach { (blend, kind) ->
            val blended = blend.first.orThrow()
            val added = checkedProperties(blended).volume - before
            assertEquals(blend.second, added, blend.second * 1e-6, "the blend adds what lies under it in the pocket")
            // The blend's face, and its end square to the edge where the pocket's back turns away; what it adds at the
            // wall lies on the wall's face.
            val names = blended.faces.map { it.name.value }.toSet()
            assertEquals(body.faces.map { it.name.value }.toSet() + setOf("$kind[$CORNER]", "$kind[$CORNER].end"), names)
        }
    }

    /**
     * What a blend whose section stands [height] under the ceiling at [s] from the side fills of the middle pocket: along
     * each line of the section, parallel to the edge, from the square through the edge's inner end out to the ring's wall.
     */
    private fun filled(height: (Double) -> Double): Double {
        val deep = Vec3(0.21213203435596367, 14.960060323160816, 0.0)
        val along = (Vec3(0.24998842608667585, 14.997916714891527, 0.0) - deep).normalized()
        val across = Vec3(-along.y, along.x, 0.0)
        val reach = { s: Double ->
            val from = deep + across * s
            val b = from dot along
            val c = (from dot from) - RADIUS * RADIUS
            if (b * b - c < 0.0) 0.0 else max(0.0, -b + sqrt(b * b - c))
        }
        val steps = 200_000
        val step = SIZE / steps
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

        /** The blend's radius or distance, nine times the side's width. */
        const val SIZE = 0.5
    }
}
