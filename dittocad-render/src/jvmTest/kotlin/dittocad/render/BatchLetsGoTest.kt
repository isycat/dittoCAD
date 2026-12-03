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
import kotlin.test.assertTrue

/**
 * A batch holds a body's slot when the body's mesh leaves the scene, for the mesh to show there again, but never the mesh
 * itself: one nothing else holds can never be shown again, and held so it kept the kernel's mesh. After a
 * chamfer edit of the RC buggy the packs kept went from 195 MB to 381 MB and stayed so at rest.
 */
class BatchLetsGoTest {
    private fun meshOf(index: Int): BodyMesh {
        val solid = Solids.cylinder(12.0, 40.0, "part $index", Frame(Vec3(index * 30.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        return Tessellator(0.01).mesh(solid).orThrow()
    }

    @Test
    fun aMeshEditedAwayIsNotHeldByItsBatch() {
        val batches = Batches(Node(), PacksMadeHere(), null, null) {}
        val kept = (0 until BODIES).map(::meshOf)
        val edited = WeakReference(meshOf(BODIES))
        batches.hold((kept + checkNotNull(edited.get())).map { HandedMesh(it, reflects = false) })
        val now = kept + meshOf(BODIES + 1)
        val (_, unused) = batches.hold(now.map { HandedMesh(it, reflects = false) })
        assertEquals(1, unused.size, "the edited body's old slot is left out")
        ManagementFactory.getMemoryMXBean().gc()
        assertNull(edited.get(), "the old mesh is let go")
    }

    @Test
    fun aMirrorImageIsHeldByABatchOfItsOwnHandFromItsSourcesMesh() {
        val batches = Batches(Node(), PacksMadeHere(), null, null) {}
        val mesh = meshOf(0)
        val bodies = listOf(HandedMesh(mesh, reflects = false), HandedMesh(mesh, reflects = true))
        val (slots, _) = batches.hold(bodies)
        val each = batches.each
        assertEquals(listOf(false, true), each.map { it.reflects }.sorted(), "one batch of each hand")
        assertTrue(each.all { batch -> batch.held.single().mesh === mesh }, "each holding the one mesh")
        assertEquals(2, batches.uploads, "each body's triangles uploaded once, from the one mesh")
        assertEquals(each.associate { it.reflects to it.held.single().slot }, mapOf(false to slots[0], true to slots[1]))
        // The mirror's plane moved: the image is the same mesh under another placement that reflects, held as it was.
        val (again, unused) = batches.hold(bodies.map { HandedMesh(it.mesh, it.reflects) })
        assertEquals(slots.toList(), again.toList(), "each body keeps its slot")
        assertEquals(emptyList(), unused)
        assertEquals(2, batches.uploads, "moving the mirror uploads nothing")
        assertEquals(each, batches.each, "and makes no batch")
    }

    private companion object {
        const val BODIES = 3
    }
}
