package dittocad.render

import de.fabmax.kool.scene.Node
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import java.lang.management.ManagementFactory
import java.lang.ref.WeakReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * A batch holds a body's slot when the body's mesh leaves the scene, for the mesh to show there again, but never the mesh
 * itself: one nothing else holds can never be shown again, and held so it kept its pack and the kernel's mesh. After a
 * chamfer edit of the RC buggy the packs kept went from 195 MB to 381 MB and stayed so at rest.
 */
class BatchLetsGoTest {
    private fun meshOf(index: Int): BodyMesh {
        val solid = Solids.cylinder(12.0, 40.0, "part $index", Frame(Vec3(index * 30.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        return Tessellator(0.01).mesh(solid).orThrow()
    }

    @Test
    fun aMeshEditedAwayIsNotHeldByItsBatch() {
        val packs = KeptPacks()
        val batches = Batches(Node(), packs, null) {}
        val kept = (0 until BODIES).map(::meshOf)
        val edited = WeakReference(meshOf(BODIES))
        batches.hold(kept + checkNotNull(edited.get()))
        val now = kept + meshOf(BODIES + 1)
        val (_, unused) = batches.hold(now)
        assertEquals(1, unused.size, "the edited body's old slot is left out")
        ManagementFactory.getMemoryMXBean().gc()
        assertNull(edited.get(), "the old mesh is let go")
        assertEquals(now.size, packs.held().size, "the packs kept are the scene's")
    }

    private companion object {
        const val BODIES = 3
    }
}
