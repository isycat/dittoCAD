package dittocad.viewport

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The reference painter draws the faded layer as the view does: its nearest surface alone, over the model, which it
 * hides by the layer's opacity; a faded part behind another never shows, and the model under it is drawn whole.
 */
class FadedLayerTest {
    private val camera = Camera(Vec3(0.0, 0.0, 0.0), 220.0, 0.6, 0.35)

    private fun cube(name: String, centre: Vec3, size: Double, colour: Rgb): SceneBody {
        val half = size / 2
        val solid = Solids.box(Vec3(size, size, size), name, Frame(centre - Vec3(half, half, half), Vec3.X, Vec3.Y)).orThrow()
        return SceneBody(name, solid, Tessellator(0.02).mesh(solid).orThrow(), colour)
    }

    private val near = cube("near", camera.facing * 40.0, 40.0, GREY)
    private val far = cube("far", camera.right * 22.0, 40.0, GREY)
    private val inContext = cube("in context", camera.facing * -50.0 - camera.right * 22.0, 50.0, RED)

    private fun marksOf(scene: Scene, faded: Set<String>): List<Mark?> =
        List(scene.faceCount + 1) { id -> scene.keyOf(id)?.takeIf { it.body in faded }?.let { FADED } }

    private fun rendered(vararg bodies: SceneBody, faded: Set<String> = setOf(near.id, far.id)): Pair<RenderedFrame, List<Mark?>> {
        val scene = Scene(bodies.toList())
        val marks = marksOf(scene, faded)
        return Rasterizer().render(scene, camera, WIDTH, HEIGHT, marks) to marks
    }

    private fun channels(argb: Int) = listOf(argb shr 16 and 0xff, argb shr 8 and 0xff, argb and 0xff)

    @Test
    fun aFadedPartBehindAnotherNeverShowsThroughIt() {
        val (both, marks) = rendered(near, inContext, far)
        val (nearOnly, nearMarks) = rendered(near, inContext)
        val farAlone = Rasterizer().render(Scene(listOf(far)), camera, WIDTH, HEIGHT)
        val layer = checkNotNull(both.faded)
        val nearIds = (1..near.mesh.faces.size).toSet()
        val overFar = both.colors.indices.filter { layer.showsAt(it) && layer.ids[it] in nearIds && farAlone.ids[it] != 0 }
        assertTrue(overFar.size > ENOUGH, "the near cube lies over the far one at ${overFar.size} pixels")
        val (shown, shownNear) = both.marked(marks) to nearOnly.marked(nearMarks)
        assertEquals(0, overFar.count { shown[it] != shownNear[it] }, "the far cube shows through the near one")
    }

    @Test
    fun theModelShowsThroughTheFadedLayerWhole() {
        val (both, marks) = rendered(near, inContext, far)
        val layer = checkNotNull(both.faded)
        val nearIds = (1..near.mesh.faces.size).toSet()
        val inContextIds = (near.mesh.faces.size + 1..near.mesh.faces.size + inContext.mesh.faces.size).toSet()
        val under = both.colors.indices.filter { layer.showsAt(it) && layer.ids[it] in nearIds && both.ids[it] in inContextIds }
        assertTrue(under.size > ENOUGH, "the near cube lies over the part in context at ${under.size} pixels")
        val shown = both.marked(marks)
        under.forEach { at ->
            val (model, faded, seen) = Triple(channels(both.colors[at]), channels(blend(layer.colors[at], FADED)), channels(shown[at]))
            (0..2).forEach { c ->
                val expected = model[c] + (faded[c] - model[c]) * FADED_OPACITY
                assertTrue(abs(seen[c] - expected) <= 1.0, "pixel $at shows ${seen[c]}, not $expected, of channel $c")
            }
        }
    }

    @Test
    fun aSceneWithNoFacesFadedHasNoLayer() {
        val (frame, _) = rendered(near, inContext, far, faded = emptySet())
        assertNull(frame.faded)
        assertEquals(Rasterizer().render(Scene(listOf(near, inContext, far)), camera, WIDTH, HEIGHT).colors.toList(), frame.colors.toList())
    }

    private companion object {
        const val WIDTH = 240
        const val HEIGHT = 180
        const val ENOUGH = 100
        val GREY = Rgb(150, 160, 175)
        val RED = Rgb(230, 60, 60)
        val FADED = Mark(Rgb(30, 32, 36), 0.2, layer = MarkLayer.FADED)
    }
}
