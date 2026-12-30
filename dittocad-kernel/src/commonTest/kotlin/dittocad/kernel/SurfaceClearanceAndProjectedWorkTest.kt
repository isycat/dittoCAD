package dittocad.kernel

import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.math.distanceTo
import dittocad.kernel.math.whereProjected
import dittocad.kernel.math.whereWithin
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.SurfaceClearance
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SurfaceClearanceAndProjectedWorkTest {
    private fun bodyWithDistantBoxes(extraCount: Int): Body {
        val faces = ArrayList<Face>((extraCount + 1) * 6)
        faces += Solids.box(Vec3(2.0, 2.0, 2.0), "near", Frame.WORLD, Tolerance.DEFAULT).orFail().faces
        for (i in 1..extraCount) {
            val frame = Frame(Vec3(100.0 + i * 5.0, 0.0, 0.0), Vec3.X, Vec3.Y)
            faces += Solids.box(Vec3(2.0, 2.0, 2.0), "far$i", frame, Tolerance.DEFAULT).orFail().faces
        }
        val body = Body(faces)
        body.faceTree
        return body
    }

    @Test
    fun whereWithinAndWhereProjectedMatchBoxTreeWhere() {
        val items = List(200) { i ->
            val x = (i % 20) * 2.0
            val y = (i / 20) * 2.0
            Aabb(x, y, 0.0, x + 1.0, y + 1.0, 1.0)
        }
        val tree = BoxTree(items)
        val probe = Aabb(6.0, 6.0, 0.0, 8.0, 8.0, 1.0)
        val limit = 3.5
        val expectedWithin = tree.where { it.distanceTo(probe) < limit }
        assertEquals(expectedWithin, tree.whereWithin(probe, limit))

        val normal = Vec3(1.0, 1.0, 0.0).normalized()
        val expectedProj = tree.where { box ->
            val c = box.center
            val s = box.size
            val reach = (abs(normal.x) * s.x + abs(normal.y) * s.y + abs(normal.z) * s.z) * 0.5
            abs((c dot normal) - 10.0) <= reach + 0.5
        }
        val actualProj = tree.whereProjected(normal) { x, y, z, reach ->
            abs((x * normal.x + y * normal.y + z * normal.z) - 10.0) <= reach + 0.5
        }
        assertEquals(expectedProj, actualProj)
    }

    @Test
    fun surfaceClearanceMatchesExactGapAndScalesIndependentlyOfDistantFaces() {
        val small = bodyWithDistantBoxes(10)
        val large = bodyWithDistantBoxes(1_000)
        val other = Solids.box(Vec3(2.0, 2.0, 2.0), "other", Frame(Vec3(0.0, 5.0, 0.0), Vec3.X, Vec3.Y), Tolerance.DEFAULT).orFail()
        other.faceTree

        val smallCheck = SurfaceClearance()
        val smallGap = smallCheck.between(small, other)
        val largeCheck = SurfaceClearance()
        val largeGap = largeCheck.between(large, other)

        assertNotNull(smallGap)
        assertNotNull(largeGap)
        assertTrue(abs(smallGap.distance - 3.0) < 1e-6)
        assertTrue(abs(largeGap.distance - 3.0) < 1e-6)
        assertEquals(smallCheck.measured, largeCheck.measured, "Expected identical measured face pairs across 10 vs 1,000 distant boxes")

        val rotated = Transform.rotation(Vec3.Z, PI / 4.0)
        val rotGap = SurfaceClearance().between(small, other, rotated, rotated)
        assertNotNull(rotGap)
        assertTrue(abs(rotGap.distance - 3.0) < 1e-6)
    }
}
