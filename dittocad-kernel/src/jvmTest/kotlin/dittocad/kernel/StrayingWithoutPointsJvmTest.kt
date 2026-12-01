package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.transformed
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * How far a triangle and each of its sides stray from a surface given by a formula is asked of the surface number by
 * number, with no point made for the middle, no corners copied out, no side's ends put in an array: a mesh refined
 * over a plate's holes and their rounded rims asks it of every triangle and side it makes, and those were an eighth
 * of what meshing it made: 1,586 bytes each triangle made, 1,297 since. A mesh made keeps its points, normals and chart
 * places as numbers, copied once from the vectors meshing works in (`FaceMeshHeldJvmTest`): 28 bytes more a triangle
 * made, for about 40 fewer held (2026-12-01).
 */
@Alone
class StrayingWithoutPointsJvmTest {
    private val tessellator = Tessellator(CHORD)

    private fun rimmed(): Body {
        val plate = (0 until HOLES).fold(box(100.0, 40.0, 10.0, name = "plate")) { body, i ->
            val frame = Frame.WORLD.copy(origin = Vec3(10.0 + 20.0 * i, 20.0, -1.0))
            Booleans.subtract(body, Solids.cylinder(3.0, 12.0, "hole$i", frame).orThrow()).orThrow()
        }
        val rims = plate.faces.single { it.name == FaceName("plate.top") }.edges.filter { it.isClosed }
        return Blends.fillet(plate, rims, 1.0, "round").orThrow()
    }

    private fun allocated(): Long =
        (ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean).getThreadAllocatedBytes(Thread.currentThread().id)

    @Test
    fun meshingAPlateWithRoundedHolesMakesNoPointToMeasureATriangle() {
        val body = rimmed()
        var moved = 0

        // Moved each time, so that nothing of the last mesh is taken again.
        fun meshed() = tessellator.mesh(body.transformed(Transform.translation(Vec3(0.001 * ++moved, 0.0, 0.0)))).orThrow()
        repeat(ROUNDS) { meshed() }
        val before = allocated()
        val mesh = meshed()
        val made = allocated() - before
        val triangles = mesh.faces.sumOf { it.triangles.size / 3 }
        val each = made.toDouble() / triangles
        assertTrue(each < BYTES_EACH, "$each bytes for each triangle made, $triangles of them")
    }

    private companion object {
        const val CHORD = 0.005
        const val HOLES = 5
        const val ROUNDS = 100
        const val BYTES_EACH = 1340.0
    }
}
