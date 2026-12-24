package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A chamfer along the edge between the two rounds at the foot of a low pocket's corner. Both rounds run on smoothly into the
 * floor, which lies ahead of the edge, so the chamfer goes on over the floor until it is level with it; at its other end the
 * edge ends under the pocket's ceiling, and so does the chamfer.
 */
class ChamferFadingIntoAFloorTest {
    /** What the pocket takes out: its floor at z = 0, its walls rounded into it by [ROUND], cut off at [HIGH] below the rounds' tops. */
    private fun cast(): Body {
        val sharp = Solids.box(Vec3(WIDE, WIDE, 2 * ROUND), "cast").orThrow()
        val foot = sharp.edges.filter { edge ->
            val ends = listOf(edge.startVertex.position, edge.endVertex.position)
            ends.all { abs(it.z) < CLOSE } && (ends.all { abs(it.x) < CLOSE } || ends.all { abs(it.y) < CLOSE })
        }
        val low = Solids.box(Vec3(WIDE, WIDE, HIGH), "low").orThrow()
        return Booleans.intersect(Blends.fillet(sharp, foot, ROUND, "foot").orThrow(), low).orThrow()
    }

    private fun pocket(): Body {
        val block = Solids.box(Vec3(WIDE, WIDE, 2 * WIDE), "block", Frame(Vec3(-WIDE / 2, -WIDE / 2, -WIDE), Vec3.X, Vec3.Y)).orThrow()
        return Booleans.subtract(block, cast()).orThrow()
    }

    private fun between(body: Body): Edge = body.edges.single { edge ->
        val ends = listOf(edge.startVertex.position, edge.endVertex.position)
        ends.all { abs(it.x - it.y) < CLOSE } && ends.any { it.distanceTo(Vec3(ROUND, ROUND, 0.0)) < CLOSE }
    }

    /** How high a round stands over the floor, [past] the line where it leaves it. */
    private fun height(past: Double): Double = if (past <= 0.0) 0.0 else ROUND - sqrt(ROUND * ROUND - past * past)

    /** The area under [height] from that line on. */
    private fun under(past: Double): Double =
        if (past <= 0.0) 0.0 else ROUND * past - (past * sqrt(ROUND * ROUND - past * past) + ROUND * ROUND * asin(past / ROUND)) / 2

    /**
     * Where the bevel's middle lies along the pocket's diagonal and over its floor, for the point of the edge's line [past]
     * the rounds' feet: its sides lie [SIZE] from that point on the rounds, square to the line there.
     */
    private fun middle(past: Double): Pair<Double, Double> {
        val slope = if (past <= 0.0) 0.0 else past / sqrt(ROUND * ROUND - past * past)
        val square = sqrt(2 + slope * slope)
        val (along, up) = slope / square to sqrt(2.0) / square
        val at = -past * sqrt(2.0)
        var (low, high) = 0.0 to SIZE
        repeat(HALVINGS) {
            val rise = (low + high) / 2
            val aside = sqrt(SIZE * SIZE - rise * rise)
            if (height(past) + rise * up < height((aside - at - rise * along) / sqrt(2.0))) low = rise else high = rise
        }
        return at + low * along to height(past) + low * up
    }

    /** What lies between the bevel, whose rulings are level, and the rounds and floor, under the ceiling: slices across the diagonal. */
    private fun filled(): Double {
        val first = sqrt(ROUND * ROUND - (ROUND - HIGH) * (ROUND - HIGH)) + SIZE
        val last = -SIZE / sqrt(2.0)
        return (0..STEPS).map { middle(first + (last - first) * it / STEPS) }.zipWithNext { (from, low), (to, high) ->
            val top = min((low + high) / 2, HIGH)
            val at = (from + to) / 2
            val side = sqrt(ROUND * ROUND - (ROUND - top) * (ROUND - top))
            val half = max(0.0, sqrt(2.0) * side + at)
            if (half == 0.0) 0.0 else 2 * (to - from) * (top * half - sqrt(2.0) * (under(side) - under(-at / sqrt(2.0))))
        }.sum()
    }

    private fun assertChamfered(body: Body, added: Double) {
        val made = Blends.chamfer(body, listOf(between(body)), SIZE, "bevel").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        assertEquals(added, MassProperties.of(made).volume - MassProperties.of(body).volume, abs(added) * CLOSE)
        assertEquals(body.faces.size + 1, made.faces.size)
        val bevel = made.faces.single { it.name.value.startsWith("bevel.") }
        val floor = made.edges.map { it to made.facesOn(it) }.single { (edge, faces) ->
            bevel in faces && abs(edge.startVertex.position.z) < CLOSE && abs(edge.endVertex.position.z) < CLOSE
        }
        assertTrue(floor.second.any { it.surface is Plane })
        assertEquals(2 * SIZE, floor.first.startVertex.position.distanceTo(floor.first.endVertex.position), CLOSE)
    }

    @Test
    fun aChamferFillsAPocketsCornerUntilItIsLevelWithTheFloor() = assertChamfered(pocket(), filled())

    @Test
    fun aChamferTakesTheSameOffTheOutsideEdgeOfTheCast() = assertChamfered(cast(), -filled())

    private companion object {
        const val WIDE = 12.0
        const val ROUND = 3.0
        const val HIGH = 0.5
        const val SIZE = 0.5
        const val STEPS = 4000
        const val HALVINGS = 60
        const val CLOSE = 1e-5
    }
}
