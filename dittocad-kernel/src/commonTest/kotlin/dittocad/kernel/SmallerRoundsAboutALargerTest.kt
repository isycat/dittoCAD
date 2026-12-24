package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A fillet along a wall, made larger than those of the short wall it turns onto at a rounded corner: larger than that wall
 * has room for, it runs out over the next one, and the smaller fillets roll on about it.
 */
class SmallerRoundsAboutALargerTest {
    private val outline = listOf(
        Vec2(0.0, 0.0),
        Vec2(LONG, 0.0),
        Vec2(LONG + SHORT * SLANT, SHORT * SLANT),
        Vec2(LONG + (SHORT - NEXT) * SLANT, (SHORT + NEXT) * SLANT),
        Vec2(0.0, (SHORT + NEXT) * SLANT),
    )

    private val sharp = Solids.extrude(Profile.polygon(outline), Frame.WORLD, DEEP, "bar").orThrow()

    private fun Edge.joins(a: Vec2, b: Vec2): Boolean = listOf(startVertex, endVertex).map { it.position }.let { (from, to) ->
        listOf(from to to, to to from).any { (p, q) -> hypot(p.x - a.x, p.y - a.y) + hypot(q.x - b.x, q.y - b.y) < NEAR }
    }

    private val part = run {
        val end = outline.zipWithNext().take(FILLETED).flatMap { (a, b) ->
            sharp.edges.filter { it.joins(a, b) && it.midpoint.z < NEAR }
        }
        val corners = listOf(outline[1], outline[2]).flatMap { at -> sharp.edges.filter { it.joins(at, at) } }
        Blends.fillet(sharp, end + corners, SMALL, "round").orThrow()
    }

    @Test
    fun theSmallerFilletsRollOnAboutTheLargerOne() {
        val along = part.faces.single { it.name.value == "round[bar.bottom|bar.side0]" }.name
        val made = Rounds.resize(part, setOf(along), LARGE, alone = true).orThrow()
        assertEquals(LARGE, Rounds.roundOf(made, along)?.radius)
        assertNear(checkedProperties(part).volume + change(), checkedProperties(made).volume)
    }

    /**
     * What the resize changes the volume by. Either part is all a ball of SMALL reaches from inside a core, the sharp part
     * SMALL within its walls, the resized one's with a fillet of LARGE - SMALL: of volume V, area S and mean curvature M over
     * its surface, a core gives V + SMALL S + SMALL² M and a ball (Steiner). The turn is that of the core's fillet off the end.
     */
    private fun change(): Double {
        val size = LARGE - SMALL
        val foot = LONG - SMALL * tan(PI / 8.0)
        val short = SHORT - SMALL * (tan(PI / 8.0) + 1.0)
        val top = short * SLANT
        val turned = asin(1.0 - top / size)
        val depth = { turn: Double -> size * (1.0 - cos(turn)) }
        val length = { turn: Double -> (size * (1.0 - sin(turn))).let { up -> foot + if (up < top) up else 2.0 * top - up } }
        val over = { of: (Double) -> Double -> simpson(0.0, turned, of) + simpson(turned, PI / 2.0, of) }
        val volume = -over { depth(it) * length(it) * size * cos(it) }
        val rolled = over { length(it) * size }
        val area = rolled - over { length(it) * size * cos(it) } - size * foot - over { depth(it) * size * cos(it) } / SLANT
        val met = { from: Double, to: Double, lean: Double ->
            simpson(from, to) { acos(lean * SLANT * sin(it)) * size * sqrt((cos(it) / SLANT) * (cos(it) / SLANT) + sin(it) * sin(it)) }
        }
        val lost = (foot + short + (size - top) / SLANT) * PI / 2.0 + size * PI / 4.0 + depth(turned) * PI / 2.0
        val curvature = (rolled / size + met(turned, PI / 2.0, 1.0) + met(0.0, turned, -1.0) - lost) / 2.0
        return volume + SMALL * area + SMALL * SMALL * curvature
    }

    private fun simpson(from: Double, to: Double, of: (Double) -> Double): Double {
        val step = (to - from) / STEPS
        val inside = (1..<STEPS).sumOf { of(from + it * step) * (2 + 2 * (it % 2)) }
        return (of(from) + inside + of(to)) * step / 3.0
    }

    private companion object {
        const val LONG = 9.0
        const val SHORT = 1.0
        const val NEXT = 3.0
        const val DEEP = 5.0
        const val SMALL = 0.3
        const val LARGE = 0.8
        const val NEAR = 1e-6
        const val STEPS = 200

        /** How many walls from the first on have their edge with the end rounded. */
        const val FILLETED = 3

        /** The sine and cosine of the half right angle the short wall leans at. */
        val SLANT = sqrt(0.5)
    }
}
