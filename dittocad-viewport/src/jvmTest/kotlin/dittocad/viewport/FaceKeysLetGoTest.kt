package dittocad.viewport

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import java.lang.management.ManagementFactory
import java.lang.ref.WeakReference
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The face keys named last for a few meshes, kept for a body drawn anew with a mesh drawn before, keep none of those
 * meshes: held, each step of a drag left its mesh, and the GPU's pack of it, held till later steps pushed it out (the RC
 * buggy's chamfer, 7 of 12 of the step meshes held after the drag, 2026-11-27).
 */
class FaceKeysLetGoTest {
    @Test
    fun theMeshesWhoseFacesWereNamedAreNotHeldByTheKeysKept() {
        val meshes = (1..STEPS).map { step ->
            val body = Solids.box(Vec3(10.0 + step, 10.0, 10.0), "box").orThrow()
            val mesh = Tessellator(TOLERANCE).mesh(body).orThrow()
            Scene(listOf(SceneBody("box", body, mesh, Rgb(1, 2, 3)))).faces.toList()
            WeakReference<BodyMesh>(mesh)
        }
        repeat(COLLECTIONS) { ManagementFactory.getMemoryMXBean().gc() }
        assertEquals(0, meshes.count { it.get() != null }, "meshes held once their scenes are gone")
    }

    private companion object {
        const val STEPS = 5
        const val TOLERANCE = 0.05
        const val COLLECTIONS = 3
    }
}
