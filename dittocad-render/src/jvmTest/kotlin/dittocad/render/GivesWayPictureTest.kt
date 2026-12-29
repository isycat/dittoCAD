package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.Mark
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A trace of how the model stood, drawn see-through on much the surfaces the model has now, meshed another way: nothing
 * of it shows through the model, and where it reaches past the model it does.
 */
class GivesWayPictureTest {
    private val camera = Camera(Vec3(0.0, 0.0, 0.0), 120.0, 0.6, 0.5)

    /** A cylinder of [radius] and [height] about the upright axis, meshed to [chord], in [colour]. */
    private fun round(name: String, radius: Double, height: Double, chord: Double, colour: Rgb, givesWay: Boolean = false): SceneBody {
        val solid = Solids.cylinder(radius, height, name, Frame(Vec3(0.0, 0.0, -height / 2), Vec3.X, Vec3.Y)).orThrow()
        val mesh = Tessellator(chord).mesh(solid).orThrow()
        // Of what stood before, only the faces are drawn.
        return SceneBody(name, solid, if (name == "was") BodyMesh(mesh.faces, emptyList()) else mesh, colour, givesWay = givesWay)
    }

    private fun drawn(name: String, vararg bodies: SceneBody): Pixels {
        val scene = Scene(bodies.toList())
        val marks = List(scene.faceCount + 1) { id -> scene.keyOf(id)?.takeIf { it.body == "was" }?.let { TRACE } }
        val frame = ModelFrame(
            scene,
            emptyList(),
            Look(marks, EDGES, 0.0),
            Framing(camera, SIZE, SIZE),
            Backdrop(BACKGROUND, null),
            emptyList(),
        )
        return ReadbackImage().pictureOf(frame).pixels().also { writeImage("gives-way-$name", it) }
    }

    /** How many pixels, away from the model's own outline, [one] and [other] draw otherwise. */
    private fun apart(one: Pixels, other: Pixels, within: (Int, Int) -> Boolean): Int = (0 until SIZE).sumOf { y ->
        (0 until SIZE).count { x ->
            within(x, y) && listOf(16, 8, 0).any { abs((one[x, y] shr it and 0xff) - (other[x, y] shr it and 0xff)) > SAME }
        }
    }

    private val now = round("now", 20.0, 30.0, 0.05, MODEL)
    private val alone = drawn("alone", now)
    private val background = drawn("none")

    private fun ofModel(x: Int, y: Int) = (-INSET..INSET).all { dy ->
        (-INSET..INSET).all { dx ->
            x + dx in 0 until SIZE && y + dy in 0 until SIZE && alone[x + dx, y + dy] != background[x + dx, y + dy]
        }
    }

    @Test
    fun onTheModelsOwnSurfacesNothingOfItShows() {
        val with = drawn("same", now, round("was", 20.02, 30.0, 0.2, GREY, givesWay = true))
        assertTrue((0 until SIZE).sumOf { y -> (0 until SIZE).count { x -> ofModel(x, y) } } > ENOUGH)
        assertEquals(0, apart(alone, with, ::ofModel))
        val through = drawn("same-in-the-way", now, round("was", 20.02, 30.0, 0.2, GREY))
        assertTrue(apart(alone, through, ::ofModel) > ENOUGH, "a body that gives no way shows there")
    }

    @Test
    fun whereItReachesPastTheModelItIsSeen() {
        val with = drawn("past", now, round("was", 20.0, 50.0, 0.2, GREY, givesWay = true))
        assertTrue(apart(alone, with) { x, y -> alone[x, y] == background[x, y] } > ENOUGH)
    }

    private companion object {
        const val SIZE = 400
        const val INSET = 4
        const val SAME = 2
        const val ENOUGH = 2000
        val MODEL = Rgb(130, 120, 200)
        val GREY = Rgb(150, 150, 150)
        val EDGES = Rgb(0, 0, 0)
        val BACKGROUND = Rgb(16, 17, 20)
        val TRACE = Mark(BACKGROUND, 0.68, opacity = 0.3)
    }
}
