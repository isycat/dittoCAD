package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * KB-07: both top edges of a wall thinner than its two fillets together filleted, at one radius together or at two one
 * after the other, the larger before or after. Where the second cannot roll on the first, the rounds run into each
 * other: each cuts away what lies outside its own round, and they meet in a ridge along the wall, below its top, where
 * the lower round takes over from the other. The wall's section is then the rectangle under the lower of the two rounds
 * at each point across it, in closed form: its volume to the last bits.
 */
class ThinWallFilletsTest {
    private val wall = box(WIDTH, LENGTH, HEIGHT, name = "wall")

    /** The top's two long edges, along y, the one at x = 0 first. */
    private fun longTopEdges(body: Body): List<Edge> = body.faces.single { it.name == FaceName("wall.top") }.edges
        .filter { edge -> abs((edge.curve.point(edge.end) - edge.curve.point(edge.start)).y) > LENGTH / 2 }
        .sortedBy { edge -> edge.curve.point(edge.start).x }

    @Test
    fun bothTopEdgesOfAWallThinnerThanTwoFilletsAreFilletedTogetherIntoARidge() = TOGETHER.forEach { radius ->
        val filleted = Blends.fillet(wall, longTopEdges(wall), radius, "round").orThrow()
        assertNear(volumeUnder(radius, radius), checkedProperties(filleted).volume, 1e-12, "both filleted $radius mm:")
    }

    @Test
    fun bothTopEdgesOfAWallThinnerThanTwoFilletsAreFilletedOneAfterTheOther() = APART.forEach { (left, right) ->
        val first = Blends.fillet(wall, longTopEdges(wall).take(1), left, "first").orThrow()
        val next = longTopEdges(first).single { edge -> first.faces.none { it.name.value.startsWith("first") && edge in it.edges } }
        val filleted = Blends.fillet(first, listOf(next), right, "second").orThrow()
        assertNear(volumeUnder(left, right), checkedProperties(filleted).volume, 1e-12, "filleted $left mm, then $right mm:")
    }

    /**
     * A second round small enough to roll on the first: its ball, touching the wall's side, would touch the top past
     * where the first round took it, and a ball of its radius touches the side and the first round. It rolls there,
     * and nothing is left of the top: the section lies under the first round as far as the ball's contact on it, and
     * under the ball from there.
     */
    @Test
    fun aSecondRoundThatReachesPastTheTopRollsOnTheFirst() {
        val (left, right) = ROLLED_ON
        val first = Blends.fillet(wall, longTopEdges(wall).take(1), left, "first").orThrow()
        val next = longTopEdges(first).single { edge -> first.faces.none { it.name.value.startsWith("first") && edge in it.edges } }
        val filleted = Blends.fillet(first, listOf(next), right, "second").orThrow()
        // The ball's centre, right from the side, lies the radii's difference from the first round's centre.
        val across = left - (WIDTH - right)
        val up = sqrt((left - right) * (left - right) - across * across)
        val contact = left - across * left / (left - right)
        val under = { u: Double ->
            (u * sqrt(maxOf(0.0, right * right - u * u)) + right * right * asin((u / right).coerceIn(-1.0, 1.0))) / 2
        }
        val centre = WIDTH - right
        val ball = (HEIGHT - left + up) * (WIDTH - contact) + under(WIDTH - centre) - under(contact - centre)
        val volume = LENGTH * (Round(left, left, true).areaUnder(0.0, contact) + ball)
        assertNear(volume, checkedProperties(filleted).volume, 1e-12, "filleted $left mm, then $right mm:")
        assertEquals(1, filleted.shells.size)
    }

    /**
     * The wall's volume with its top edge at x = 0 rounded by [left] and the one at x = [WIDTH] by [right]: its section
     * under the lower of the two rounds, each the wall's top where it has none, integrated piece by piece between where
     * a round starts and where the two cross, each piece under a circle's arc or a line in closed form.
     */
    private fun volumeUnder(left: Double, right: Double): Double {
        val rounds = listOf(Round(left, left, true), Round(right, WIDTH - right, false))
        val lower = { x: Double -> rounds.minBy { it.height(x) } }
        val crossing = bisected { x -> rounds[0].height(x) - rounds[1].height(x) }
        val cuts = (listOf(0.0, WIDTH, crossing) + rounds.map { it.centre }).filter { it in 0.0..WIDTH }.distinct().sorted()
        return LENGTH * cuts.zipWithNext().sumOf { (from, to) -> lower((from + to) / 2).areaUnder(from, to) }
    }

    /** A round of [radius] about the line at [centre] across the wall, [radius] below its top, on its [left] or right. */
    private class Round(val radius: Double, val centre: Double, val left: Boolean) {
        private fun rounded(x: Double) = if (left) x < centre else x > centre

        fun height(x: Double): Double = if (rounded(x)) HEIGHT - radius + rise(x - centre) else HEIGHT

        /** How far above its centre's height the round stands [u] across from its centre. */
        private fun rise(u: Double) = sqrt(maxOf(0.0, radius * radius - u * u))

        /** The area under it from [from] to [to], one side of its centre. */
        fun areaUnder(from: Double, to: Double): Double {
            if (!rounded((from + to) / 2)) return HEIGHT * (to - from)
            val under = { u: Double ->
                (u * rise(u) + radius * radius * asin((u / radius).coerceIn(-1.0, 1.0))) / 2
            }
            return (HEIGHT - radius) * (to - from) + under(to - centre) - under(from - centre)
        }
    }

    /** Where [gap], rising across the wall from below nothing to above it, comes to nothing: halved to its last bit. */
    private fun bisected(gap: (Double) -> Double): Double {
        var (low, high) = 0.0 to WIDTH
        while (true) {
            val middle = (low + high) / 2
            if (middle <= low || middle >= high) return middle
            if (gap(middle) <= 0.0) low = middle else high = middle
        }
    }

    private companion object {
        const val WIDTH = 2.0
        const val LENGTH = 30.0
        const val HEIGHT = 10.0

        // Half the wall, where the rounds meet tangent in a half round, and past it to the whole wall.
        val TOGETHER = listOf(1.0, 1.2, 1.5, 1.9, 2.0)

        // The smaller first and the larger first, and a round larger than the wall after a small one.
        val APART = listOf(1.2 to 1.5, 1.5 to 1.2, 0.5 to 1.8, 0.9 to 1.3, 1.0 to 2.5)

        // A round after one so much larger that a ball of the second touches the wall's side and the first round.
        val ROLLED_ON = 1.8 to 0.5
    }
}
