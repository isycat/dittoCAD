package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

/** A pocket's rim that turns two inside corners [SHORT] apart, filleted wider than that: its fillets meet in mitres. */
class ShortInsideCornerTest {
    @Test
    fun theFilletsOfAPocketsRimMeetInMitresOverAnEdgeShorterThanTheyAreWide() {
        val body = pocketed()
        assertMitred(body, Blends.fillet(body, rimOf(body), WIDE, "f").orThrow())
    }

    @Test
    fun aRimsFilletsResizedToMoreThanAnEdgeOfItIsLongMeetInMitres() {
        val body = pocketed()
        val narrow = Blends.fillet(body, rimOf(body), SHORT / 2, "f").orThrow()
        val rim = Rounds.of(narrow).mapTo(LinkedHashSet()) { it.face }
        assertEquals(RIM_EDGES, rim.size)
        assertMitred(body, Rounds.resize(narrow, rim, WIDE, alone = true).orThrow())
    }

    /** Each side wall loses the fillet's depth over the front's outline set back, parted at the mitre, as far as the ceiling's arc. */
    private fun assertMitred(body: Body, made: Body) {
        val half = tan(PI / 8)
        val side = (0 until STEPS).sumOf { step ->
            val depth = (step + 0.5) * WIDE / STEPS
            val cut = WIDE - sqrt(WIDE * WIDE - (WIDE - depth) * (WIDE - depth))
            val ceiling = SHORT + if (depth < WIDE * (1 - sqrt(0.5))) half * WIDE - WIDE + cut else -depth
            val leaning = DEEP * sqrt(2.0) - depth + minOf(half * depth, SHORT * sqrt(0.5))
            cut * (leaning + maxOf(0.0, ceiling + half * depth)) * WIDE / STEPS
        }
        val ceiling = WIDTH * WIDE * WIDE * (half - PI / 8)
        assertEquals(body.properties.volume - ceiling - 2 * side, checkedProperties(made).volume, NEAR)
        assertEquals(body.faces.size + RIM_EDGES, made.faces.size, "the part's faces and the fillets, no end of a cut")
        assertEquals(body.faces.size, made.faces.count { it.surface is Plane }, "every other face is one of the part's")
    }

    private fun pocketed(): Body {
        val block = listOf(Vec2(-DEEP, DEEP), Vec2(-DEEP, -DEEP), Vec2(DEEP, -DEEP), Vec2(0.0, 0.0), Vec2(0.0, DEEP))
        val (inner, outer) = -DEEP / 2 to 2 * DEEP
        val hollow = listOf(Vec2(inner, SHORT + inner), Vec2(inner, -outer), Vec2(outer, -outer), Vec2(outer, SHORT + outer))
        val extruded = { outline: List<Vec2>, from: Double, length: Double, name: String ->
            Solids.extrude(Profile.polygon(outline), Frame(Vec3(0.0, -from, 0.0), Vec3.X, Vec3.Z), length, name).orThrow()
        }
        return Booleans.subtract(extruded(block, -WIDTH, 3 * WIDTH, "block"), extruded(hollow, 0.0, WIDTH, "pocket")).orThrow()
    }

    private fun rimOf(body: Body): List<Edge> = body.edges.filter { edge ->
        val at = edge.midpoint
        val along = listOf(edge.startVertex, edge.endVertex).map { it.position }
        val inFront = along.all { abs(it.x - maxOf(0.0, -it.z)) <= NEAR }
        inFront && at.z <= SHORT + NEAR && at.z > -DEEP + NEAR && along.all { it.y <= NEAR && it.y >= -WIDTH - NEAR } && !alongLine(along)
    }.also { assertEquals(RIM_EDGES, it.size) }

    /** Whether an edge between [ends] is a piece of the line the front leans out below. */
    private fun alongLine(ends: List<Vec3>): Boolean = ends.all { abs(it.z) <= NEAR }

    private companion object {
        const val DEEP = 10.0
        const val WIDTH = 6.0
        const val SHORT = 0.2
        const val WIDE = 1.0
        const val RIM_EDGES = 5
        const val NEAR = 1e-6
        const val STEPS = 100_000
    }
}
