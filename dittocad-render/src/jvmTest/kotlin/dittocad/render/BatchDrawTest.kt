package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.mesh.movedTo
import dittocad.kernel.topology.transformed
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.Mark
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDTH = 640
private const val HEIGHT = 400
private const val BODIES = 58

/** Faces the pointer is moved over, one a frame. */
private const val HOVERS = 40

/** Edits of one body, one after another, as dragging a chamfer makes them. */
private const val EDITS = 12

/** The most batches a view keeps before it makes them into one ([Batches]): two draws each. */
private const val MOST_DRAWS = 2 * 8

/**
 * The draws a frame of opaque bodies takes, counted: two for a model of any number of bodies (its faces and its lines),
 * as many after it is turned or a body moved, two more for each batch of bodies changed since, and never more than a
 * few batches' worth. A model of 211 bodies took 422 draws a frame before, each costing the render thread time.
 */
class BatchDrawTest {
    private fun body(index: Int, height: Double = 40.0): SceneBody {
        val at = Frame(Vec3((index % 8) * 70.0, (index / 8) * 50.0, 0.0), Vec3.X, Vec3.Y)
        val solid = Solids.cylinder(12.0, height, "part $index", at).orThrow()
        return SceneBody("body $index", solid, Tessellator(0.01).mesh(solid).orThrow(), Rgb(205, 209, 238))
    }

    private val bodies = (0 until BODIES).map { body(it) }
    private val camera = Camera.framing(bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
    private val look = Look(List(bodies.sumOf { it.mesh.faces.size } + 1) { null }, Rgb(14, 15, 18), 1.0)

    private fun frame(scene: Scene, turned: Double = 0.0) =
        ModelFrame(scene, emptyList(), look, Framing(camera.orbited(turned, 0.0), WIDTH, HEIGHT), Backdrop(BACKGROUND, null), emptyList())

    @Test
    fun opaqueBodiesTakeTwoDrawsHoweverManyThereAre() {
        val view = OffscreenView()
        view.drawOnly(frame(Scene(bodies)))
        assertEquals(2, view.bodyDraws, "$BODIES bodies are drawn in one batch")
        assertEquals(BODIES, view.uploads, "each body's mesh is built once")
        repeat(10) { view.drawOnly(frame(Scene(bodies), 0.1 * it)) }
        assertEquals(2, view.bodyDraws, "turning the view keeps the batch")

        // A body moved is its mesh in another place: its slot moves, nothing is built.
        val first = bodies.first()
        val moved = first.body.transformed(Transform.translation(Vec3(0.0, 0.0, 5.0)))
        val movedScene = Scene(listOf(SceneBody(first.id, moved, first.mesh.movedTo(moved), first.color)) + bodies.drop(1))
        view.drawOnly(frame(movedScene))
        assertEquals(2, view.bodyDraws, "moving a body keeps the batch")
        assertEquals(BODIES, view.uploads, "moving a body builds nothing")

        // A body changed is a new mesh: built alone into a batch of its own, the rest kept.
        val changed = Scene(listOf(body(0, height = 55.0)) + bodies.drop(1))
        val writes = view.faceStateWrites
        view.drawOnly(frame(changed))
        assertEquals(
            changed.bodies.first().mesh.faces.size,
            view.faceStateWrites - writes,
            "a changed body writes its own faces' states, and no other body's",
        )
        assertEquals(4, view.bodyDraws, "a changed body is a batch of its own")
        assertEquals(BODIES + 1, view.uploads, "changing one body builds that body alone")

        // Edit after edit: the batches are made into one before they grow many.
        var scene = changed
        for (edit in 1..EDITS) {
            scene = Scene(listOf(body(0, height = 55.0 + edit)) + scene.bodies.drop(1))
            view.drawOnly(frame(scene))
            assertTrue(view.bodyDraws <= MOST_DRAWS, "after $edit edits the bodies take ${view.bodyDraws} draws")
        }
        // As a chamfer is dragged: each step builds the body it changes, and none of the bodies it leaves as they were.
        assertEquals(BODIES + 1 + EDITS, view.uploads, "$EDITS edits of one body build that body $EDITS times, and nothing else")
    }

    @Test
    fun hoveringBuildsWritesAndDrawsNothingMore() {
        val view = OffscreenView()
        val scene = Scene(bodies)
        view.drawOnly(frame(scene))
        val (uploads, writes, draws) = Triple(view.uploads, view.slotWrites, view.bodyDraws)
        val faceWrites = view.faceStateWrites
        // The pointer moves from face to face: each frame lights another, which changes the look alone.
        val faces = look.marks.size
        repeat(HOVERS) { step ->
            val lit = 1 + step * (faces - 1) / HOVERS
            val hovered = Look(List(faces) { if (it == lit) Mark(Rgb(80, 140, 230), 0.3) else null }, look.edges, look.lineWidth)
            view.drawOnly(ModelFrame(scene, emptyList(), hovered, Framing(camera, WIDTH, HEIGHT), Backdrop(BACKGROUND, null), emptyList()))
        }
        assertEquals(uploads, view.uploads, "hovering builds no body")
        assertEquals(writes, view.slotWrites, "hovering writes no body's slot")
        // Each hover lights one face and puts out the one lit before: two faces' states a hover, the first one alone.
        assertEquals(2 * HOVERS - 1, view.faceStateWrites - faceWrites, "a hover writes the faces it lights and puts out, no other")
        assertEquals(draws, view.bodyDraws, "hovering draws the bodies as before")
    }
}
