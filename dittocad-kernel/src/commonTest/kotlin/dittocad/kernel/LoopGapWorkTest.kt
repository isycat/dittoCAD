package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.MeshWork
import dittocad.kernel.mesh.Tessellator
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A round plate of holes meshed: how near each hole's rim runs to the plate's outline, whose box holds them all, is
 * measured only at the points of each within reach of the other's box, not at every point of both (most of meshing a
 * file's faces outside their charts, MiniSB, 2026-11-20). Counted in points measured, never timed.
 */
class LoopGapWorkTest {
    @Test
    fun aHolesRimIsMeasuredAgainstTheOutlineOnlyWhereItCouldComeNear() {
        val disc = Solids.cylinder(OUTER, THICK, "plate", Frame.WORLD).orThrow()
        val plate = (0 until ACROSS * ACROSS).fold(disc) { body, k ->
            val at = Vec3(PITCH * (k % ACROSS - (ACROSS - 1) / 2.0), PITCH * (k / ACROSS - (ACROSS - 1) / 2.0), -THICK)
            Booleans.subtract(body, Solids.cylinder(RADIUS, 3 * THICK, "hole$k", Frame.WORLD.copy(origin = at)).orThrow()).orThrow()
        }
        val before = MeshWork.gaps
        Tessellator(CHORD).mesh(plate).orThrow()
        val measured = MeshWork.gaps - before
        assertTrue(measured <= MOST, "$measured points measured for the gaps of ${ACROSS * ACROSS} holes")
    }

    private companion object {
        const val OUTER = 20.0
        const val THICK = 2.0
        const val ACROSS = 4
        const val PITCH = 6.0
        const val RADIUS = 1.0
        const val CHORD = 0.02

        // 8,320 as every point of each was measured.
        const val MOST = 5_000L
    }
}
