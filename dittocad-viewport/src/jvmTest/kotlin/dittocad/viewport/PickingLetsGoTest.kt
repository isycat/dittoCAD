package dittocad.viewport

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import java.lang.management.ManagementFactory
import java.lang.ref.WeakReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * A picking that put its bodies in a tree of its own, its bodies too changed from the picking before's to keep that
 * one's, keeps none of the bodies before: the tree it was given was held beside the one it made, and with it every body
 * the scene before drew, 646 of the RC buggy's moved meshes at rest (2026-12-01).
 */
class PickingLetsGoTest {
    private fun scene(size: Double): Scene = Scene(
        (0 until BODIES).map { index ->
            val at = Frame.WORLD.copy(origin = Vec3(index * 20.0, 0.0, 0.0))
            val body = Solids.box(Vec3(size, size, size), "box$index", at).orThrow()
            SceneBody("box$index", body, Tessellator(TOLERANCE).mesh(body).orThrow(), Rgb(1, 2, 3))
        },
    )

    private val down = Ray(Vec3(5.0, 5.0, 100.0), Vec3(0.0, 0.0, -1.0))

    @Test
    fun aPickingWhoseTreeIsItsOwnKeepsNoBodyOfThePickingBefore() {
        val (next, before) = following()
        assertNotNull(next.faceAt(down), "the first box picked again")
        repeat(COLLECTIONS) { ManagementFactory.getMemoryMXBean().gc() }
        assertEquals(0, before.count { it.get() != null }, "meshes of the picking before held by the one after")
        assertNotNull(next.faceAt(down))
    }

    // The picking after one of the scene of boxes of 10 mm, the boxes now 11 mm, and the meshes of those before; the
    // picking before let go.
    private fun following(): Pair<Picking, List<WeakReference<BodyMesh>>> {
        val scene = scene(10.0)
        val first = Picking(scene)
        assertNotNull(first.faceAt(down), "the first box picked")
        return Picking(scene(11.0), first) to scene.bodies.map { WeakReference<BodyMesh>(it.mesh) }
    }

    private companion object {
        const val BODIES = 12
        const val TOLERANCE = 0.05
        const val COLLECTIONS = 3
    }
}
