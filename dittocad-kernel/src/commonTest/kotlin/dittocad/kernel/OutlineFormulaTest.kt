package dittocad.kernel

import dittocad.kernel.construct.OutlineFormula
import dittocad.kernel.math.Vec2
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** An outline's formula holds exactly the points the outline holds, and its turned formula exactly the rest. */
class OutlineFormulaTest {
    private fun leftOf(points: List<Vec2>, edge: Int, p: Vec2): Boolean {
        val a = points[edge]
        val b = points[(edge + 1) % points.size]
        return (b - a).cross(p - a) > 0.0
    }

    private fun holds(formula: OutlineFormula, points: List<Vec2>, p: Vec2): Boolean = when (formula) {
        is OutlineFormula.Side -> leftOf(points, formula.edge, p)
        is OutlineFormula.All -> formula.parts.all { holds(it, points, p) }
        is OutlineFormula.Any -> formula.parts.any { holds(it, points, p) }
    }

    /** Even-odd crossing of a ray to the right. */
    private fun inside(points: List<Vec2>, p: Vec2): Boolean = points.indices.count { i ->
        val a = points[i]
        val b = points[(i + 1) % points.size]
        (a.y > p.y) != (b.y > p.y) && p.x < a.x + (p.y - a.y) / (b.y - a.y) * (b.x - a.x)
    } % 2 == 1

    private fun agrees(points: List<Vec2>, seed: Int) {
        val formula = OutlineFormula.of(points, points.indices.toList())
        val turned = formula.turned()
        val random = Random(seed)
        val (lowX, highX) = points.minOf { it.x } - 1 to points.maxOf { it.x } + 1
        val (lowY, highY) = points.minOf { it.y } - 1 to points.maxOf { it.y } + 1
        repeat(SAMPLES) {
            val p = Vec2(lowX + random.nextDouble() * (highX - lowX), lowY + random.nextDouble() * (highY - lowY))
            val within = inside(points, p)
            assertEquals(within, holds(formula, points, p), "outline $seed at $p")
            // Turned, each side is the right of its edge: a point on no edge's line lies left or right of each.
            val out = when (turned) {
                is OutlineFormula.Side -> !leftOf(points, turned.edge, p)
                else -> !holds(formula, points, p)
            }
            assertEquals(!within, out, "outline $seed turned at $p")
        }
    }

    @Test
    fun aCombsFormulaHoldsWhatTheCombHolds() {
        val teeth = (0 until TEETH).flatMap { i ->
            val x = 2.0 * i
            listOf(Vec2(x, 0.0), Vec2(x + 1, 0.0), Vec2(x + 1, -HEIGHT - i % 2), Vec2(x + 2, -HEIGHT - i % 2))
        }
        agrees(listOf(Vec2(2.0 * TEETH, 1.0), Vec2(0.0, 1.0)) + teeth, 1)
    }

    @Test
    fun aSpiralsFormulaHoldsWhatTheSpiralHolds() {
        val outer = (0..TURNS).map { i -> Vec2(cos(i * PI / 4) * (2.0 + i * 0.4), sin(i * PI / 4) * (2.0 + i * 0.4)) }
        val inner = (0..TURNS).reversed().map { i -> Vec2(cos(i * PI / 4) * (1.0 + i * 0.4), sin(i * PI / 4) * (1.0 + i * 0.4)) }
        agrees(outer + inner, 2)
    }

    @Test
    fun jaggedStarsFormulasHoldWhatTheStarsHold() {
        repeat(STARS) { seed ->
            val random = Random(seed + 10)
            val corners = 5 + random.nextInt(40)
            agrees(
                (0 until corners).map { i ->
                    Vec2(cos(2 * PI * i / corners), sin(2 * PI * i / corners)) * (0.3 + random.nextDouble() * 3)
                },
                seed + 10,
            )
        }
    }

    private companion object {
        const val SAMPLES = 4000
        const val TEETH = 9
        const val HEIGHT = 3.0
        const val TURNS = 20
        const val STARS = 60
    }
}
