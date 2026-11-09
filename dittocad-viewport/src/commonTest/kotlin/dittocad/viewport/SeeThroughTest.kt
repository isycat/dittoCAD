package dittocad.viewport

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Faces painted see-through by their mark, and the projector that projects a frame's points as the camera does. */
class SeeThroughTest {
    private val block = Solids.box(Vec3(30.0, 30.0, 30.0), "block").orThrow()
    private val scene = Scene(listOf(SceneBody("block", block, Tessellator(0.05).mesh(block).orThrow(), Rgb(150, 160, 175))))
    private val camera = Camera.framing(block.bounds)

    private fun alphas(opacity: Double?): Set<Int> {
        val marks = List(scene.faces.size + 1) { id -> if (id == 0 || opacity == null) null else Mark(Rgb(0, 0, 0), 0.0, opacity) }
        val painted = Painter(DepthOrder.of(scene)).paint(camera, WIDTH, HEIGHT, Look(marks, Rgb(0, 0, 0), 1.0))
        return painted.faces.indices.filter { painted.faces[it] != 0 }
            .flatMap { triangle -> (0 until CORNERS).map { painted.colors[triangle * CORNERS + it] ushr ALPHA } }.toSet()
    }

    @Test
    fun aFaceMarkedSeeThroughIsPaintedWithItsOpacityAndAnyOtherSolid() {
        assertEquals(setOf((SEE_THROUGH * FULL).toInt()), alphas(SEE_THROUGH))
        assertEquals(setOf(FULL), alphas(null))
        assertEquals(setOf(FULL), alphas(1.0))
    }

    @Test
    fun theProjectorProjectsEveryPointAsTheCameraDoes() {
        val points = listOf(Vec3(0.0, 0.0, 0.0), Vec3(30.0, 30.0, 30.0), Vec3(-12.5, 40.0, 7.0), Vec3(15.0, 15.0, 15.0))
        val cameras = listOf(
            camera,
            camera.copy(projection = Projection.ORTHOGRAPHIC),
            Camera.framing(block.bounds, yaw = 2.2, pitch = -0.6),
            Camera.framing(block.bounds, yaw = -PI / 2, pitch = 0.02).copy(projection = Projection.PERSPECTIVE),
        )
        for (each in cameras) {
            val projector = Projector(each, WIDTH, HEIGHT)
            for (point in points) {
                val expected = each.project(point, WIDTH, HEIGHT)
                val into = FloatArray(2)
                assertEquals(expected != null, projector.projectInto(point, into, 0))
                expected?.let {
                    assertEquals(it.pixel.x.toFloat(), into[0], 1e-3f)
                    assertEquals(it.pixel.y.toFloat(), into[1], 1e-3f)
                }
            }
        }
        // Behind the eye of a perspective view, nothing.
        val near = camera.copy(projection = Projection.PERSPECTIVE)
        val behind = near.eye + near.facing * 10.0
        assertNull(Projector(near, WIDTH, HEIGHT).project(behind))
        assertTrue(!Projector(near, WIDTH, HEIGHT).projectInto(behind, FloatArray(2), 0))
    }

    private companion object {
        const val WIDTH = 200
        const val HEIGHT = 150
        const val CORNERS = 3
        const val ALPHA = 24
        const val FULL = 255
        const val SEE_THROUGH = 0.4
    }
}
