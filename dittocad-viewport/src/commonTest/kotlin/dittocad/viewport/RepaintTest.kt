package dittocad.viewport

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame

/**
 * A frame is painted once: the same view with the same look is the frame painted last, so a window redrawn for
 * anything else repaints nothing (the Wabeco lag); the same view with another look, as when the pointer lights a face,
 * is that frame coloured again, exactly as painting it afresh colours it.
 */
class RepaintTest {
    private val block = Solids.box(Vec3(30.0, 30.0, 30.0), "block").orThrow()
    private val scene = Scene(listOf(SceneBody("block", block, Tessellator(0.05).mesh(block).orThrow(), Rgb(150, 160, 175))))
    private val order = DepthOrder.of(scene)
    private val camera = Camera.framing(block.bounds)
    private val plain = Look(List(scene.faces.size + 1) { null }, Rgb(0, 0, 0), 1.5)

    // The first face lit, as the pointer lights it, and the edges of it lit with it.
    private val lit = Look(List(scene.faces.size + 1) { if (it == 1) Mark(Rgb(80, 140, 230), 0.4) else null }, Rgb(0, 0, 0), 1.5)

    @Test
    fun theSameViewWithTheSameLookIsTheFrameAlreadyPainted() {
        val painter = Painter(order)
        val first = painter.paint(camera, WIDTH, HEIGHT, plain)
        assertSame(first, painter.paint(camera, WIDTH, HEIGHT, plain))
        assertNotSame(first, painter.paint(camera.copy(yaw = camera.yaw + TURN), WIDTH, HEIGHT, plain))
        assertNotSame(first, painter.paint(camera, WIDTH + 1, HEIGHT, plain))
    }

    @Test
    fun anotherLookColoursTheFrameAsPaintingItAfreshDoes() {
        val painter = Painter(order)
        painter.paint(camera, WIDTH, HEIGHT, plain)
        val recoloured = painter.paint(camera, WIDTH, HEIGHT, lit)
        val afresh = Painter(order).paint(camera, WIDTH, HEIGHT, lit)
        assertContentEquals(afresh.positions, recoloured.positions)
        assertContentEquals(afresh.faces, recoloured.faces)
        assertContentEquals(afresh.colors, recoloured.colors)
        // And back again.
        assertContentEquals(Painter(order).paint(camera, WIDTH, HEIGHT, plain).colors, painter.paint(camera, WIDTH, HEIGHT, plain).colors)
    }

    @Test
    fun aViewCutAtTheNearPlaneIsPaintedAfreshForAnotherLook() {
        // So near the block that the near plane cuts its faces: corners mixed from two are painted again, not recoloured.
        val inside = camera.copy(target = Vec3(15.0, 15.0, 15.0), distance = 1.0, projection = Projection.PERSPECTIVE)
        val painter = Painter(order)
        painter.paint(inside, WIDTH, HEIGHT, plain)
        assertContentEquals(Painter(order).paint(inside, WIDTH, HEIGHT, lit).colors, painter.paint(inside, WIDTH, HEIGHT, lit).colors)
    }

    private companion object {
        const val WIDTH = 320
        const val HEIGHT = 240
        const val TURN = 0.01
    }
}
