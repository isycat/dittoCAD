package dittocad.kernel

import dittocad.kernel.check.Finding
import dittocad.kernel.check.Inherited
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * What an operation made is found to have that its operands did not by holding each of its findings against the
 * operands' findings near it alone. A file's solid of hundreds of loose edges, each found again in what a blend of one
 * edge made of it, had each finding held against every one of the operand's that said the same: hundreds times
 * hundreds at each step of a chamfer's edit.
 */
class InheritedFindingsTest {
    @Test
    fun aFindingIsHeldAgainstTheOperandsFindingsNearItAlone() {
        val said = "an edge lies off a face"
        val spread = (0 until SIDE).flatMap { i -> (0 until SIDE).map { j -> Finding(said, Vec3(i * PITCH, j * PITCH, 0.0)) } }
        val other = spread.map { Finding("a vertex is off its curve", it.at) }
        val inherited = Inherited(spread + other, NEAR)
        spread.forEach { finding ->
            val moved = finding.at!! + Vec3(NEAR / 2, -NEAR / 3, NEAR / 4)
            val held = inherited.near(Finding(said, moved), moved)
            assertTrue(finding in held, "the operand's own finding at ${finding.at} is among those near it")
            assertTrue(held.size <= MOST_HELD && held.all { it.said == finding.said }, "${held.size} held against one of ${spread.size}")
        }
    }

    private companion object {
        const val SIDE = 30
        const val PITCH = 1.0
        const val NEAR = 0.01
        const val MOST_HELD = 1
    }
}
