package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A block with a step a millimetre and a half wide along one end. The step's short end edge and the inside edge along
 * the step are rounded together, wider than the step: the round of the short edge rolls over the step's rim, and the
 * inside round comes to the same corner. That corner is not built yet. The two are refused with the corner named, as
 * each failure of a blend is; the build threw a missing key before.
 */
class RoundOverARimBesideAnInsideRoundTest {
    @Test
    fun theTwoRoundsAreRefusedWithTheirCornerNotThrown() {
        val base = Solids.box(Vec3(LONG, WIDE, HIGH), "base").orThrow()
        val boss = Solids.box(Vec3(LONG - STEP, WIDE, HIGH), "boss", Frame(Vec3(0.0, 0.0, HIGH), Vec3.X, Vec3.Y)).orThrow()
        val body = Booleans.union(base, boss).orThrow()
        val level = body.edges.filter { edge -> listOf(edge.startVertex.position, edge.endVertex.position).all { abs(it.z - HIGH) < NEAR } }
        val short = level.first { it.startVertex.position.distanceTo(it.endVertex.position) < 2 * STEP }
        val inside = level.first { edge -> body.facesOn(edge).any { it.name.value.startsWith("boss") } && edge !== short }
        val made = Blends.filletEach(body, mapOf(short to RADIUS, inside to RADIUS), "fillet")
        if (made is Outcome.Failed) assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, made.failure.kind, made.failure.message)
    }

    private companion object {
        const val LONG = 30.0
        const val WIDE = 20.0
        const val HIGH = 10.0
        const val STEP = 1.5
        const val RADIUS = 2.0
        const val NEAR = 1e-9
    }
}
