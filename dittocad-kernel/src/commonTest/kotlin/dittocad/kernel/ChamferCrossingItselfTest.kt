package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A chamfer of the rim of a shallow groove's round bottom on a slanting end, wider than the round: its side in the groove
 * comes back through itself, and past the piece
 * picked the chamfer goes on round the rest and along the groove's low walls until the block's top ends it.
 */
class ChamferCrossingItselfTest {
    /** A block under y = 0, its end the plane y + z = 0, with a groove along z whose 45 degree walls run into a bottom of two radii. */
    private fun grooved(): Body {
        val outline = ProfileLoop.Path(
            Vec2(-WIDE, -WIDE),
            listOf(
                Segment.LineTo(Vec2(WIDE, -WIDE)),
                Segment.LineTo(Vec2(WIDE, 0.0)),
                Segment.LineTo(Vec2(WALLS.x - WALLS.y, 0.0)),
                Segment.LineTo(WALLS),
                Segment.ArcTo(outline(SPLIT * ROUND), SIDE, false),
                Segment.ArcTo(outline(-SPLIT * ROUND), MIDDLE, false),
                Segment.ArcTo(Vec2(-WALLS.x, WALLS.y), Vec2(-SIDE.x, SIDE.y), false),
                Segment.LineTo(Vec2(WALLS.y - WALLS.x, 0.0)),
                Segment.LineTo(Vec2(-WIDE, 0.0)),
                Segment.LineTo(Vec2(-WIDE, -WIDE)),
            ),
        )
        val bar = Solids.extrude(Profile(outline), Frame(Vec3(0.0, 0.0, -FAR), Vec3.X, Vec3.Y), 2 * FAR, "bar").orThrow()
        val down = Vec3(0.0, 1.0, -1.0).normalized()
        val past = Solids.box(Vec3(2 * FAR, 2 * FAR, 2 * FAR), "end", Frame(Vec3.X * -FAR - down * FAR, Vec3.X, down)).orThrow()
        return Booleans.subtract(bar, past).orThrow()
    }

    /** How far the groove has turned at [s] along it from its bottom, whose round runs on into a wider one either side. */
    private fun turnAt(s: Double): Double =
        (if (abs(s) < SPLIT * ROUND) abs(s) / ROUND else minOf(SPLIT + (abs(s) - SPLIT * ROUND) / WIDER, PI / 4)) * sign(s)

    /** The groove's outline at [s]. */
    private fun outline(s: Double): Vec2 {
        val turn = turnAt(abs(s))
        val on = maxOf(0.0, abs(s) - SPLIT * ROUND - (PI / 4 - SPLIT) * WIDER)
        val round = if (turn > SPLIT) SIDE + Vec2(sin(turn), -cos(turn)) * WIDER else MIDDLE + Vec2(sin(turn), -cos(turn)) * ROUND
        return (round + Vec2(cos(turn), sin(turn)) * on).let { Vec2(it.x * sign(s), it.y) }
    }

    /** The chamfer's section square to the rim at [s]: the rim's point, the way the rim runs, and the ends of its two setbacks. */
    private inner class Section(s: Double) {
        val at = outline(s).let { Vec3(it.x, it.y, -it.y) }
        private val turn = turnAt(s)
        val travel = Vec3(cos(turn), sin(turn), -sin(turn)).normalized()
        val onEnd = (travel cross Vec3(0.0, 1.0, 1.0)).normalized() * SIZE
        val inGroove = (
            generateSequence(0.0 to (if (s < 0) -SIZE else SIZE)) { (near, far) ->
                val half = (near + far) / 2
                if (foot(s - half).length < SIZE) half to far else near to half
            }.first { (near, far) -> abs(far - near) < CLOSE * CLOSE }
            ).let { foot(s - it.first) }

        /** The way from the rim to where the section crosses the groove's outline at [s]. */
        private fun foot(s: Double): Vec3 = outline(s).let { Vec3(it.x, it.y, heightOver(it.x, it.y)) - at }

        private fun heightOver(x: Double, y: Double) = at.z - ((x - at.x) * travel.x + (y - at.y) * travel.y) / travel.z

        /** Where the line across the groove at height [y] and [z] along it crosses the section, if within it. */
        fun crossing(y: Double, z: Double): Double? {
            val x = at.x - ((y - at.y) * travel.y + (z - at.z) * travel.z) / travel.x
            val (a, b) = shares(Vec3(x, y, z) - at)
            return x.takeIf { a >= 0.0 && b >= 0.0 && a + b <= 1.0 }
        }

        private fun shares(p: Vec3): Pair<Double, Double> {
            val normal = onEnd cross inGroove
            return ((p cross inGroove) dot normal) / (normal dot normal) to ((onEnd cross p) dot normal) / (normal dot normal)
        }
    }

    /** What lies in one section or more, of the block: summed over lines across the groove, each between one section and the next. */
    private fun taken(): Double {
        val sections = (0..SECTIONS).map { Section((2.0 * it / SECTIONS - 1.0) * REACH) }
        return (0 until (REACH / CELL).toInt()).sumOf { j ->
            val y = -(j + 0.5) * CELL
            val open = halfOpenAt(y)
            (0 until (REACH / CELL).toInt()).sumOf { k ->
                val crossed = sections.map { it.crossing(y, -y - (k + 0.5) * CELL) }
                    .zipWithNext { a, b -> if (a == null || b == null) null else minOf(a, b) to maxOf(a, b) }
                lengthOf(crossed.filterNotNull(), open) * CELL * CELL
            }
        }
    }

    /** The length the [spans] of a line cover together, further than [open] from the groove's middle. */
    private fun lengthOf(spans: List<Pair<Double, Double>>, open: Double): Double =
        spans.flatMap { (a, b) -> listOf(a to minOf(b, -open), maxOf(a, open) to b) }.filter { (a, b) -> a < b }.sortedBy { it.first }
            .fold(0.0 to -FAR) { (sum, reached), (a, b) -> sum + maxOf(0.0, b - maxOf(a, reached)) to maxOf(reached, b) }.first

    /** Half the groove's width at height [y], found by halving the way along its outline; none under its bottom. */
    private fun halfOpenAt(y: Double): Double = generateSequence(0.0 to FAR) { (low, high) ->
        val half = (low + high) / 2
        if (outline(half).y < y) half to high else low to half
    }.first { (low, high) -> high - low < CLOSE }.let { outline(it.first).x }

    @Test
    fun aChamferWiderThanTheRoundItRunsInIsTrimmedWhereItCrossesItself() {
        val body = grooved()
        val rim = body.edges.filter { it.curve is Ellipse && abs(it.midpoint.y + it.midpoint.z) < CLOSE }.minBy { abs(it.midpoint.x) }
        val made = Blends.chamfer(body, listOf(rim), SIZE, "chamfer").orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT))
        val bevels = made.faces.filter { it.name.value.startsWith("chamfer.") }
        assertTrue(bevels.isNotEmpty() && bevels.all { it.name.value.startsWith("chamfer.chamfer.face") }, "no wall is left at an end")
        assertEquals(body.faces.size + bevels.size, made.faces.size)
        val gone = MassProperties.of(body).volume - MassProperties.of(made).volume
        val expected = taken()
        assertEquals(expected, gone, expected * NEAR)
    }

    private companion object {
        const val ROUND = 0.3
        const val WIDER = 0.35
        const val SIZE = 0.5
        const val AXIS = 0.18
        const val WIDE = 3.0
        const val FAR = 8.0
        const val CLOSE = 1e-6

        /** How far the grid's cells and sections leave the volume they sum from the whole. */
        const val NEAR = 5e-3
        const val SPLIT = PI / 6
        const val REACH = 1.5
        const val CELL = 0.0125
        const val SECTIONS = 8000

        /** The middles of the bottom's round and of the wider one it runs on into at one side, and where the wall there sets out. */
        val MIDDLE = Vec2(0.0, AXIS)
        val SIDE = MIDDLE + Vec2(sin(SPLIT), -cos(SPLIT)) * (ROUND - WIDER)
        val WALLS = SIDE + Vec2(sin(PI / 4), -cos(PI / 4)) * WIDER
    }
}
