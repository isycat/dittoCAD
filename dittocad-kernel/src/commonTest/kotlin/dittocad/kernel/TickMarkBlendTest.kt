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
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The kernel comparison's Wabeco "Anneau gradué" (report 405): a ring's tick marks notched a twenty-fifth of a millimetre
 * into its round wall, and one notch's top edge filleted or chamfered half a millimetre, ten times wider than the faces
 * beside it. On this ring the blend runs on past them and is made, sound. Wabeco's own ring refuses it, its blend
 * running past the wall it would end on; that is said so, "too large", with the size to change.
 */
class TickMarkBlendTest {
    /**
     * A ring of radius 15 and 2.6 high with a tick mark cut into its wall, as Wabeco's: two sides at 45° from the wall
     * down to an arc about the ring's axis [DEEP] inside it, from half a millimetre up to the top.
     */
    private fun ring(): Body {
        val disc = cylinder(RADIUS, HIGH, name = "ring")
        val inner = RADIUS - DEEP
        val (x, y) = HALF to sqrt(inner * inner - HALF * HALF)
        val out = 0.1
        val tick = Profile(
            ProfileLoop.Path(
                Vec2(x, y),
                listOf(
                    Segment.ArcTo(Vec2(-x, y), Vec2(0.0, 0.0), true),
                    Segment.LineTo(Vec2(-x - out, y + out)),
                    Segment.LineTo(Vec2(x + out, y + out)),
                    Segment.LineTo(Vec2(x, y)),
                ),
            ),
        )
        // The tick and its neighbours either side, a hundred to the turn.
        return listOf(-1, 0, 1).fold(disc) { body, k ->
            val turn = k * 2 * PI / TICKS
            val frame = Frame(Vec3(0.0, 0.0, 0.5), Vec3(cos(turn), sin(turn), 0.0), Vec3(-sin(turn), cos(turn), 0.0))
            Booleans.subtract(body, Solids.extrude(tick, frame, HIGH, "tick$k").orThrow()).orThrow()
        }
    }

    /** A top edge of the notch: a short line on the ring's top, on a side of the V. */
    private fun notchTop(body: Body) = body.edges.filter { edge ->
        edge.curve is Line && abs(edge.midpoint.z - HIGH) < 1e-9 && edge.midpoint.x > 0.0 && edge.midpoint.x < HALF * 2
    }.also { assertEquals(1, it.size, "one top edge of the notch's side") }

    @Test
    fun aBlendWiderThanATickMarksFacesRunsOnPastThem() {
        val body = ring()
        val before = checkedProperties(body).volume
        listOf(Blends.fillet(body, notchTop(body), 0.5, "f"), Blends.chamfer(body, notchTop(body), 0.5, "c")).forEach { made ->
            assertTrue(checkedProperties(made.orThrow()).volume < before, "the blend takes from the ring")
        }
    }

    private companion object {
        const val RADIUS = 15.0
        const val HIGH = 2.6
        const val DEEP = 0.04
        const val HALF = 0.212
        const val TICKS = 100
    }
}
