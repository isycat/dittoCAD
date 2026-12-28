package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An inside upright filleted after the rim it runs into: its ball rolls on along the rim's seam, and no flat is left under it. */
class InsideUprightUnderARimTest {
    private fun cut(at: Vec3, x: Double, y: Double): Body = Booleans.subtract(box(90.0, 60.0, 24.0), box(x, y, 40.0, at, "cut")).orThrow()

    private fun level(body: Body, z: Double): List<Edge> =
        body.edges.filter { edge -> listOf(edge.midpoint, edge.startVertex.position).all { abs(it.z - z) < 1e-6 } }

    private fun uprights(body: Body, x: ClosedFloatingPointRange<Double>, y: ClosedFloatingPointRange<Double>): List<Edge> =
        body.edges.filter { edge ->
            val along = edge.endVertex.position - edge.startVertex.position
            edge.curve is Line && along.cross(Vec3.Z).length < 1e-6 && edge.midpoint.x in x && edge.midpoint.y in y
        }

    private fun volume(body: Body): Double = MassProperties.of(body).volume

    @Test
    fun aSmallerUprightRollsOnAlongTheRimsSeam() {
        val ell = cut(Vec3(45.0, 30.0, -8.0), 60.0, 60.0)
        for ((rim, upright) in listOf(8.0 to 3.0, 5.0 to 5.0, 3.0 to 3.0, 3.0 to 1.0)) {
            val rimmed = Blends.fillet(ell, level(ell, 24.0), rim, "rim").orThrow()
            val made = Blends.filletMade(rimmed, uprights(rimmed, 44.9..45.1, 29.9..30.1), upright, "inner").orThrow()
            val said = "rim $rim, upright $upright"
            val faces = made.faces.filter { it.name.value.startsWith("inner[") }
            assertEquals(1, faces.count { it.surface is Cylinder }, said)
            assertEquals(1, faces.count { it.surface is Pipe }, said)
            assertTrue(faces.none { it.surface is Plane }, said)
            faces.forEach { assertSmoothRound(made, it, said) }
            // A concave fillet adds to the part: at least the upright's below the rim, no more than up to the top.
            val section = (4.0 - PI) / 4 * upright * upright
            assertTrue(volume(made) - volume(rimmed) in section * (24.0 - rim)..section * 24.0, said)
        }
    }

    /** Uprights that each come out clean alone come out the same made together. */
    @Test
    fun aPocketsUprightsMadeTogetherAreAsEachAlone() {
        val pocket = cut(Vec3(20.0, 15.0, 12.0), 50.0, 30.0)
        val floored = Blends.fillet(pocket, level(pocket, 12.0), 3.0, "floor").orThrow()
        val all = uprights(floored, 19.0..71.0, 14.0..46.0)
        assertEquals(4, all.size)
        val before = volume(floored)
        val alone = volume(Blends.filletMade(floored, all.take(1), 8.0, "wall").orThrow()) - before
        val together = Blends.filletMade(floored, all, 8.0, "wall").orThrow()
        assertEquals(4 * alone, volume(together) - before, 1e-3)
        assertEquals(4, together.faces.count { it.name.value.startsWith("wall[") })
    }

    private fun assertSmoothRound(body: Body, face: Face, said: String) {
        // The part's bottom stays square to the fillet.
        for (edge in face.edges.filter { it.midpoint.z > 1e-6 }) {
            for (step in 1..9) {
                val at = edge.curve.point(edge.start + (edge.end - edge.start) * step / 10)
                val (one, other) = body.facesOn(edge).map { it.normalAt(at) }
                assertTrue(one.cross(other).length < 1e-4, "$said: a crease at $at")
            }
        }
    }
}
