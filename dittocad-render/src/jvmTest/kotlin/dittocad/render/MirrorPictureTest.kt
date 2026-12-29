package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.transformed
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import dittocad.viewport.Framing
import dittocad.viewport.HiddenLayer
import dittocad.viewport.Look
import dittocad.viewport.Mark
import dittocad.viewport.MeshPlacing
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A mirror image drawn from its source's mesh under a placement that reflects looks as the same image laid out as a
 * volume of its own does: its outside faces drawn, its inside ones left out, in the picture, seen through, and in the
 * pass of the faces seen at each pixel, which a hidden layer reads. And the view uploads no second mesh for it.
 */
@OptIn(MeshPlacing::class)
class MirrorPictureTest {
    private val camera = Camera(Vec3(-OFFSET, 0.0, 0.0), DISTANCE, YAW, PITCH)
    private val solid = Solids.box(Vec3(SIZE, SIZE * 0.6, SIZE * 0.8), "source", Frame(Vec3(0.0, -10.0, -5.0), Vec3.X, Vec3.Y)).orThrow()
    private val mesh = Tessellator(0.02).mesh(solid).orThrow()
    private val mirror = Transform.reflection(Vec3(-OFFSET, 0.0, 0.0), Vec3(1.0, 0.0, 0.0))
    private val source = SceneBody("source", solid, mesh, GREY)

    /** The image as a placement of the source's own mesh. */
    private val placed = SceneBody("image", solid, mesh, GREY, placement = mirror)

    /** The image laid out: the source's volume reflected, meshed as a volume of its own. */
    private val laid = solid.transformed(mirror).let { SceneBody("image", it, Tessellator(0.02).mesh(it).orThrow(), GREY) }

    /** The image's faces in [scene] that face the eye ([toward]) or away from it, by the way they are drawn. */
    private fun imageFaces(image: SceneBody, toward: Boolean): List<FaceKey> = image.mesh.faces.filter { face ->
        val normal = image.placedAlong(face.normals.first())
        (normal dot camera.facing > 0) == toward
    }.map { FaceKey(image.id, it.face) }

    private fun frameOf(image: SceneBody, through: Boolean, hidden: Boolean): ModelFrame {
        val scene = Scene(listOf(source, image))
        val seenThrough = if (through) imageFaces(image, toward = true).map(scene::idOf).toSet() else emptySet()
        val marks = List(scene.faceCount + 1) { id -> if (id in seenThrough) Mark(GREY, 0.0, SEEN_THROUGH) else null }
        val layers = if (hidden) listOf(HiddenLayer(imageFaces(image, toward = false), HIDDEN_ARGB, 0.08f, 0.3f, 7f, 2f)) else emptyList()
        return ModelFrame(scene, emptyList(), Look(marks, EDGES, 1.5), Framing(camera, WIDTH, HEIGHT), Backdrop(BACKGROUND, null), layers)
    }

    private fun drawn(name: String, frame: ModelFrame): Pixels =
        ReadbackImage().pictureOf(frame).pixels().also { writeImage("mirror-$name", it) }

    /** The pixels where [a] and [b] differ by more than rounding. */
    private fun differing(a: Pixels, b: Pixels): Int = a.argb.indices.count { i ->
        (0..3).any { c -> abs((a.argb[i] shr (8 * c) and 0xff) - (b.argb[i] shr (8 * c) and 0xff)) > SAME }
    }

    private fun compare(name: String, through: Boolean, hidden: Boolean) {
        val fromSource = drawn("$name-placed", frameOf(placed, through, hidden))
        val ownMesh = drawn("$name-laid", frameOf(laid, through, hidden))
        val shown = ownMesh.argb.count { (it and 0xffffff) != (BACKGROUND.red shl 16 or (BACKGROUND.green shl 8) or BACKGROUND.blue) }
        assertTrue(shown > ENOUGH, "the model shows at $shown pixels")
        val differ = differing(fromSource, ownMesh)
        assertTrue(differ <= MOST_DIFFERING, "$name: the image placed differs from the image laid out at $differ pixels")
    }

    @Test
    fun aMirrorImageShowsItsOutsideFaces() = compare("plain", through = false, hidden = false)

    @Test
    fun aMirrorImageSeenThroughShowsItsOutsideFaces() = compare("through", through = true, hidden = false)

    @Test
    fun theFacesSeenOnAMirrorImageAreItsOutsideOnes() = compare("hidden", through = false, hidden = true)

    @Test
    fun aMirrorImageUploadsNoMeshOfItsOwnAndMovingTheMirrorUploadsNothing() {
        val view = OffscreenView()
        view.drawOnly(frameOf(placed, through = false, hidden = false))
        val (uploads, shaders) = view.uploads to view.bodyShaders
        val moved =
            SceneBody("image", solid, mesh, GREY, placement = Transform.reflection(Vec3(-OFFSET - 5.0, 0.0, 0.0), Vec3(1.0, 0.0, 0.0)))
        view.drawOnly(frameOf(moved, through = false, hidden = false))
        assertEquals(uploads, view.uploads, "moving the mirror's plane uploads nothing")
        assertEquals(shaders, view.bodyShaders, "and makes no shader")
    }

    private companion object {
        const val WIDTH = 320
        const val HEIGHT = 240
        const val DISTANCE = 200.0
        const val YAW = 0.6
        const val PITCH = 0.35
        const val SIZE = 40.0
        const val OFFSET = 8.0
        const val SEEN_THROUGH = 0.5
        const val HIDDEN_ARGB = 0xff4c8dff.toInt()

        // Enough pixels for the comparison to say something.
        const val ENOUGH = 2000

        // How many levels two draws of the same pixel may differ by, for the shaders' rounding, and how many pixels may
        // differ more, along edges whose triangles are split the other way.
        const val SAME = 2
        const val MOST_DIFFERING = 40
        val GREY = Rgb(150, 160, 175)
        val EDGES = Rgb(14, 15, 18)
    }
}
