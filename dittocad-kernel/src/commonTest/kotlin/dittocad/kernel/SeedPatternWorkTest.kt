package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.mesh.MeshWork
import dittocad.kernel.mesh.Tessellator
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A curved face is seeded with a pattern of even triangles, row by row, each row's points between the boundary's pieces
 * it crosses. Each piece is weighed against the rows its height spans, not every piece against every row: half a ring
 * meshed four times as finely has about twice the pieces and twice the rows, and about twice the weighing, not four
 * times as each against each was. Counted, never timed.
 */
class SeedPatternWorkTest {
    private fun weighed(chord: Double): Long {
        val ring = Solids.revolve(Profile.circle(MINOR, Vec2(MAJOR, 0.0)), Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), PI, "ring")
            .orThrow()
        val before = MeshWork.weighed
        Tessellator(chord).mesh(ring).orThrow()
        return MeshWork.weighed - before
    }

    @Test
    fun fourTimesFinerIsAboutTwiceTheWeighing() {
        val coarse = weighed(CHORD)
        val fine = weighed(CHORD / 4)
        assertTrue(coarse > 0, "the ring is seeded")
        assertTrue(fine < 3 * coarse, "pieces weighed against rows: $fine four times finer against $coarse")
    }

    private companion object {
        const val MAJOR = 20.0
        const val MINOR = 5.0
        const val CHORD = 0.01
    }
}
