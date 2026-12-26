package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A chamfer of one of the two rounds at a gap's root, on a rim narrower than the chamfer that stands out from a shaft: beside
 * the short root between the rounds it narrows to nothing halfway, and the other round stays as it is.
 */
class ChamferNarrowingBesideARootTest {
    /** A shaft that carries a slab on its end, with a gap in the slab whose root lies [ROOT] from the shaft's axis. */
    private val body: Body by lazy {
        val outline = ProfileLoop.Path(
            Vec2(-WIDE, -WIDE),
            listOf(
                Segment.LineTo(Vec2(MOUTH, -WIDE)),
                Segment.LineTo(Vec2(MOUTH, -HALF_ROOT - ROUND)),
                Segment.LineTo(Vec2(ROOT + ROUND, -HALF_ROOT - ROUND)),
                Segment.ArcTo(Vec2(ROOT, -HALF_ROOT), Vec2(ROOT + ROUND, -HALF_ROOT), counterclockwise = false),
                Segment.LineTo(Vec2(ROOT, HALF_ROOT)),
                Segment.ArcTo(Vec2(ROOT + ROUND, HALF_ROOT + ROUND), Vec2(ROOT + ROUND, HALF_ROOT), counterclockwise = false),
                Segment.LineTo(Vec2(MOUTH, HALF_ROOT + ROUND - LEAN * (MOUTH - ROOT - ROUND))),
                Segment.LineTo(Vec2(MOUTH, WIDE)),
                Segment.LineTo(Vec2(-WIDE, WIDE)),
                Segment.LineTo(Vec2(-WIDE, -WIDE)),
            ),
        )
        val slab = Solids.extrude(Profile(outline), Frame.WORLD, THICK, "slab").orThrow()
        val shaft = Solids.cylinder(SHAFT, THICK, "shaft", Frame(Vec3(0.0, 0.0, -THICK), Vec3.X, Vec3.Y)).orThrow()
        Booleans.union(slab, shaft).orThrow()
    }

    /** The rim of the round on one [side] of the gap, 1 where the gap's wall leans in and -1 where it goes straight on. */
    private fun rimOf(side: Int): Edge = body.edges.single { edge ->
        val middle = Vec3(ROOT + ROUND - ROUND * sqrt(1.0 / 2), side * (HALF_ROOT + ROUND * sqrt(1.0 / 2)), 0.0)
        edge.midpoint.distanceTo(middle) < CLOSE
    }

    private fun sum(from: Double, to: Double, of: (Double) -> Double): Double =
        (0 until STEPS).sumOf { of(from + (it + 1.0 / 2) * (to - from) / STEPS) } * (to - from) / STEPS

    /** What a chamfer [wide] across takes of a section whose rim is [rim] wide. */
    private fun section(wide: Double, rim: Double): Double = min(wide, rim).let { wide * it - it * it / 2 }

    /** What the cone round a round's axis takes, seen from there, at each angle from [from] to half a turn, where the gap's side lies [side] off. */
    private fun underTheCone(from: Double, side: (Double) -> Double): Double {
        val reach = ROUND + SIZE
        val upTo = { r: Double -> reach * r * r / 2 - r * r * r / 3 }
        return sum(from, PI) { angle ->
            val away = (ROOT + ROUND) * cos(angle) + HALF_ROOT * sin(angle)
            val within = away * away - (hypot(ROOT + ROUND, HALF_ROOT).let { it * it } - SHAFT * SHAFT)
            val shaft = if (away < 0.0 && within > 0.0) -away - sqrt(within) else reach
            val (low, high) = side(angle) to min(reach, shaft)
            if (low < high) upTo(high) - upTo(low) else 0.0
        }
    }

    /** What is taken beside the root, up to halfway along it. */
    private fun besideTheRoot(): Double = sum(0.0, HALF_ROOT) { gone ->
        section(SIZE * (1 - (gone / HALF_ROOT).let { it * it }), ROOT - sqrt(SHAFT * SHAFT - (HALF_ROOT - gone).let { it * it }))
    }

    private fun chamferedAt(side: Int, taken: Double) {
        val made = Blends.chamfer(body, listOf(rimOf(side)), SIZE, "bevel").orThrow()
        assertTrue(BodyCheck.findings(made).isEmpty())
        assertEquals(taken, MassProperties.of(body).volume - MassProperties.of(made).volume, CLOSE)
        assertEquals(body.faces.size + 1, made.faces.size, "the bevel is the one new face")
        assertEquals(setOf(SHAFT, ROUND), made.faces.mapNotNull { (it.surface as? Cylinder)?.radius }.toSet())
        val other = rimOf(-side)
        assertTrue(made.edges.any { it.midpoint.distanceTo(other.midpoint) < CLOSE }, "the other round's rim is left whole")
    }

    @Test
    fun aBevelNarrowsBesideTheRootAndRunsOnOverTheWallItMeetsAtAKink() {
        val round = underTheCone(0.0) { if (it < PI / 2) ROUND / hypot(1.0, LEAN) / cos(it - atan2(1.0, LEAN)) else ROUND }
        chamferedAt(1, round + besideTheRoot())
    }

    @Test
    fun aBevelNarrowsWithinItsOwnSizeBesideALongEdge() {
        val besideTheWall = sum(0.0, SIZE) { section(SIZE * (1 - (it / SIZE) * (it / SIZE)), SIZE) }
        chamferedAt(-1, underTheCone(PI / 2) { ROUND } + besideTheRoot() + besideTheWall)
    }

    private companion object {
        const val SHAFT = 7.0
        const val ROOT = 7.1875
        const val ROUND = 0.625
        const val HALF_ROOT = 0.05
        const val LEAN = 0.15
        const val MOUTH = 9.5
        const val WIDE = 9.0
        const val THICK = 3.0
        const val SIZE = 0.5
        const val CLOSE = 1e-5
        const val STEPS = 100_000
    }
}
