package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Framed
import dittocad.kernel.geometry.forgetKeptEvaluations
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class SplineFrameIdentityTest {
    private val crease = Vec2(0.5, 0.5)
    private val interior = Vec2(0.27, 0.61)

    @Test
    fun aSecondOrderEvaluationKeepsTheExactFirstOrderFrame() = forEachPatch { sheet ->
        val expected = listOf(crease, interior).associateWith { sheet.copy().frame(it) }
        forgetKeptEvaluations()
        expected.forEach { (uv, frame) ->
            assertEquals(frame, sheet.curved(uv).frame())
        }
        checkKept(sheet, expected)
    }

    @Test
    fun incomingSlopesAtAKnotLeaveBothOrdinaryFramesIntact() = forEachPatch { sheet ->
        val expected = listOf(crease, interior).associateWith { sheet.frame(it) }
        val outgoing = sheet.curved(crease)
        assertEquals(expected.getValue(crease), outgoing.frame())
        assertNotEquals(outgoing.du, sheet.curved(crease, beforeU = true).du)
        checkKept(sheet, expected)
        assertNotEquals(outgoing.dv, sheet.curved(crease, beforeV = true).dv)
        checkKept(sheet, expected)
        val incoming = sheet.curved(crease, beforeU = true, beforeV = true)
        assertNotEquals(outgoing.du, incoming.du)
        assertNotEquals(outgoing.dv, incoming.dv)
        checkKept(sheet, expected)
    }

    private fun checkKept(sheet: BSplineSurface, expected: Map<Vec2, List<Long>>) {
        val before = sheet.evaluations
        expected.forEach { (uv, frame) -> assertEquals(frame, sheet.frame(uv)) }
        assertEquals(0L, sheet.evaluations - before)
    }

    private fun BSplineSurface.frame(uv: Vec2): List<Long> =
        DoubleArray(Framed.SIZE).also { framed(uv.x, uv.y, it, keep = true) }.map { it.toBits() }

    private fun BSplineSurface.Curved.frame(): List<Long> =
        listOf(point, du, dv).flatMap { listOf(it.x.toBits(), it.y.toBits(), it.z.toBits()) }

    private fun forEachPatch(check: (BSplineSurface) -> Unit) {
        try {
            for (degree in 1..4) {
                val knots = List(degree + 1) { 0.0 } + List(degree) { 0.5 } + List(degree + 1) { 1.0 }
                val indices = -degree..degree
                val net = indices.map { i ->
                    indices.map { j ->
                        val height = 2.0 * maxOf(0, i) + 3.0 * maxOf(0, j) + 0.1 * i * j
                        Vec3(i.toDouble(), j.toDouble(), height)
                    }
                }
                val weights = indices.map { i -> indices.map { j -> 1.0 + (i + degree) * 0.07 + (j + degree) * 0.11 } }
                forgetKeptEvaluations()
                check(BSplineSurface(degree, degree, knots, knots, net))
                forgetKeptEvaluations()
                check(BSplineSurface(degree, degree, knots, knots, net, weights))
            }
        } finally {
            forgetKeptEvaluations()
        }
    }
}
