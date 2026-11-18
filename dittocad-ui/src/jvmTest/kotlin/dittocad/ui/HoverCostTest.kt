package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Camera
import dittocad.viewport.Picking
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What the pointer costs moving over a model of Wabeco's size and more, counted, never timed: the boxes, corners and
 * pieces of edges a pick looks at grow far slower than the model, and lighting what it is over works nothing out twice.
 */
class HoverCostTest {
    private fun plate(index: Int): SceneBody {
        val (x, y) = (index % ROW) * 70.0 to (index / ROW) * 50.0
        val plate = Solids.box(Vec3(60.0, 40.0, 20.0), "plate $index", Frame(Vec3(x, y, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val drilled = Booleans.subtract(
            plate,
            Solids.cylinder(12.0, 40.0, "bore $index", Frame(Vec3(x + 30.0, y + 20.0, -10.0), Vec3.X, Vec3.Y)).orThrow(),
        ).orThrow()
        return SceneBody("body $index", drilled, Tessellator(CHORD).mesh(drilled).orThrow(), Rgb(205, 209, 238))
    }

    /** The points the scene's meshes hold, and the work one pick does on average over a grid of the screen. */
    private fun pickWork(bodies: Int): Pair<Int, Long> {
        val scene = Scene((0 until bodies).map(::plate))
        val picking = Picking(scene).also { it.warm { true } }
        val pickables = Pickables(scene).also { runBlocking { it.warm() } }
        val camera = Camera.framing(scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
        val aim = Aim(scene, picking, camera, WIDTH to HEIGHT, SNAP)
        val pixels = (0 until WIDTH step GRID).flatMap { x -> (0 until HEIGHT step GRID).map { y -> Offset(x.toFloat(), y.toFloat()) } }
        val before = picking.work.count + pickables.work.count
        pixels.forEach { pickables.pickAt(it, aim, { true }, VERTEX, EDGE) }
        val points = scene.bodies.sumOf { body -> body.mesh.faces.sumOf { it.positions.size } }
        return points to (picking.work.count + pickables.work.count - before) / pixels.size
    }

    @Test
    fun aChangedVolumeFindsItsEdgesAndCornersWhenFirstAskedNotAsItsSceneIsMade() {
        // As each step of a drag makes a new scene with one volume changed: the window's thread makes the new scene's
        // pickables, and finds nothing of the changed volume until a pick or the warming aside asks.
        val first = Pickables(Scene((0 until FEW).map(::plate))).also { runBlocking { it.warm() } }
        val changed = Scene((0 until FEW).map { if (it == 0) plate(FEW) else plate(it) })
        val next = Pickables(changed, first)
        assertEquals(0L, next.work.count, "work done as the scene's pickables were made")
        runBlocking { next.warm() }
        assertTrue(next.work.count > 0, "warmed, the changed volume's edges were found")
        assertEquals(first.vertices.size, next.vertices.size, "as many corners")
    }

    @Test
    fun aPickLooksAtFarLessThanTheModelHolds() {
        val (fewPoints, few) = pickWork(FEW)
        val (manyPoints, many) = pickWork(MANY)
        println("A pick: $few steps over $fewPoints points, $many over $manyPoints")
        assertTrue(manyPoints > 600_000, "the model holds only $manyPoints points")
        assertTrue(many * SHARE < manyPoints, "a pick took $many steps over $manyPoints points")
        assertTrue(many < few * MANY / FEW / 2, "a pick's work grew from $few to $many with the model, ${MANY / FEW} times the size")
    }

    @Test
    fun theSelectionAndThePartUnderThePointerAreEachWorkedOutOnce() {
        val (part, _) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm"))
        val session = Session(part, "block")
        val face = session.scene.faces.first()
        session.view.select(face)
        val under = Selection.Part(session.view.drawing.partOf(face.body))
        val before = session.view.highlighted.work.count
        // Each frame of a hover in the document asks for both, as the viewport lights them.
        repeat(HOVERS) {
            highlightedFaces(session, session.view.selection)
            highlightedFaces(session, under)
        }
        assertEquals(2L, session.view.highlighted.work.count - before, "the faces lit were worked out again while hovering")
        assertEquals(session.scene.faces.filter { it.body == face.body }, highlightedFaces(session, under))
        assertEquals(listOf(face), highlightedFaces(session, Selection.Faces(listOf(face))))
    }

    private companion object {
        const val ROW = 16
        const val FEW = 16
        const val MANY = 256
        const val CHORD = 0.0001
        const val WIDTH = 1920
        const val HEIGHT = 1080
        const val GRID = 40
        const val SNAP = 8f
        const val VERTEX = 8f
        const val EDGE = 5f

        // A pick looks at under one in this many of the model's points.
        const val SHARE = 200
        const val HOVERS = 20
    }
}
