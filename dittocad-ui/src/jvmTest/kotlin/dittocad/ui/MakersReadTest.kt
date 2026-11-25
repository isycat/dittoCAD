package dittocad.ui

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.model.evaluation.makerOf
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import java.lang.management.ManagementFactory
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Prisms in the scene, each of [SIDES] walls: a large file's parts are of many faces each. */
private const val PRISMS = 15
private const val SIDES = 64

/**
 * The most reading a new mesh's faces' makers may allocate a face, as each step of an edit reads the edited body's: about
 * 1.5 times the 17 bytes measured on 2026-11-24. Each face's maker was copied out of its name anew, and its place in
 * the mesh boxed: 92 bytes a face.
 */
private const val BYTES_A_FACE = 25L

/** The faces of a mesh new to the scene, as an edit's result is, are told by their makers with little garbage. */
@Alone
class MakersReadTest {
    private fun scene(at: Double) = Scene(
        (0 until PRISMS).map { index ->
            val corners = (0 until SIDES).map { side -> Vec2(10 * cos(2 * PI * side / SIDES), 10 * sin(2 * PI * side / SIDES)) }
            val prism = Solids.extrude(
                Profile.polygon(corners),
                Frame(Vec3(index * 25.0, at, 0.0), Vec3.X, Vec3.Y),
                20.0,
                "P$index",
            ).orThrow()
            SceneBody("P$index", prism, Tessellator().mesh(prism).orThrow(), Rgb(202, 209, 238))
        },
    )

    private fun allocated(): Long {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return threads.getThreadAllocatedBytes(Thread.currentThread().threadId())
    }

    @Test
    fun aNewMeshsFacesAreToldByTheirMakersWithoutCopyingEachName() {
        // Warmed on other meshes: the code compiled, as a drag's later steps find it.
        repeat(3) { MadeFaces.of(scene(it * 100.0)).of(dittocad.model.document.FeatureId("P0")) }
        val scene = scene(-100.0)
        val faces = scene.faces.size
        val before = allocated()
        val made = MadeFaces.of(scene)
        val each = (allocated() - before) / faces
        println("telling faces by their makers allocates $each bytes a face, $faces faces")
        val makers = scene.faces.map(::makerOf).distinct()
        makers.forEach { maker ->
            assertEquals(scene.faces.filter { makerOf(it) == maker }, made.of(maker).map { it.key }, "$maker's faces")
        }
        assertTrue(each <= BYTES_A_FACE, "telling faces by their makers allocates $each bytes a face, over $BYTES_A_FACE")
    }
}
