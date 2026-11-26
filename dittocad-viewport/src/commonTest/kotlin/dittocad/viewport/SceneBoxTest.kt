package dittocad.viewport

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A scene's box is its meshes' boxes joined: what the view's centre, its framing and the origin planes' reach go by, so
 * none of them works out a volume's exact bounds, and the bodies drawn after a scene's own are bounded once however many
 * scenes draw them (the RC buggy, half a second at each release of a turn, 2026-11-26).
 */
class SceneBoxTest {
    private val grey = Rgb(150, 150, 150)

    private fun body(index: Int): SceneBody {
        val frame = Frame(Vec3(index * 3.0, index * 1.0, 0.0), Frame.WORLD.x, Frame.WORLD.y)
        val box = Solids.box(Vec3(1.0, 2.0, 3.0), "b$index", frame).orThrow()
        return SceneBody("b$index", box, Tessellator().mesh(box).orThrow(), grey)
    }

    @Test
    fun aScenesBoxHoldsEveryMeshAndTheBodiesAfterItsOwnAreBoundedOnce() {
        val after = SceneBodies((1 until 6).map(::body))
        val first = Scene(listOf(body(0)), after)
        val second = Scene(listOf(body(0)), after)
        val box = checkNotNull(first.box)
        first.bodies.forEach { body ->
            val mesh = checkNotNull(body.mesh.box)
            assertTrue(box.contains(mesh.min, 1e-9) && box.contains(mesh.max, 1e-9), "${body.id}'s mesh is in the scene's box")
        }
        assertEquals(Vec3(0.0, 0.0, 0.0), box.min)
        assertEquals(Vec3(16.0, 7.0, 3.0), box.max)
        checkNotNull(second.box)
        assertSame(after.box, after.box, "the bodies after a scene's own bounded once")
    }

    @Test
    fun anEmptySceneHasNoBox() {
        assertEquals(null, Scene(emptyList()).box)
    }
}
