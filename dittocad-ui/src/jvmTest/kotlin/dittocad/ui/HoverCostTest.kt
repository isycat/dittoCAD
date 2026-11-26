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

    /**
     * The pointer passing over a volume whose edges and trees are not made yet makes none of them: it finds the face, and
     * the edges and corners once the warming aside has made them (the RC buggy's first hover back in a part, 59 ms on the
     * window's thread, 2026-11-26). A click still finds every one.
     */
    @Test
    fun hoveringMakesNoVolumesEdgesOrTrees() {
        val scene = Scene((0 until FEW).map(::plate))
        val picking = Picking(scene).also { it.warm { true } }
        val pickables = Pickables(scene)
        val camera = Camera.framing(scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
        val aim = Aim(scene, picking, camera, WIDTH to HEIGHT, SNAP)
        val corner = scene.corners.map { it.second }.first { aim.visible(it) }
        val at = checkNotNull(camera.project(corner, WIDTH, HEIGHT)).pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }
        val hovered = pickables.pickAt(at, aim, { true }, VERTEX, EDGE, builtOnly = true)
        assertTrue(hovered !is Pick.OnVertex && hovered !is Pick.OnEdge, "nothing of a volume not yet warmed: $hovered")
        assertEquals(null, pickables.nearestDrawnTo(Offset(0f, 0f), aim), "nor the nearest of its edges")
        // The tree of volumes' boxes walked, a few nodes: no volume's edges found, which would be hundreds.
        val looked = pickables.work.count
        runBlocking { pickables.warm() }
        assertTrue(looked * 10 < pickables.work.count - looked, "$looked looked at, against ${pickables.work.count - looked} to warm")
        assertTrue(pickables.pickAt(at, aim, { true }, VERTEX, EDGE, builtOnly = true) is Pick.OnVertex, "warmed, its corner")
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

    /**
     * The first pick over a large model, before the warming aside has run, finds the edges and corners only of the bodies
     * near the pointer: bounding the bodies for the tree of them found every body's (the RC buggy's first hover, 70 MB on
     * the window's thread).
     */
    @Test
    fun aFirstPickFindsTheEdgesOnlyOfBodiesNearThePointer() {
        val scene = Scene((0 until MANY).map(::plate))
        val all = Pickables(scene).also { runBlocking { it.warm() } }.work.count
        val pickables = Pickables(scene)
        val camera = Camera.framing(scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
        val aim = Aim(scene, Picking(scene).also { it.warm { true } }, camera, WIDTH to HEIGHT, SNAP)
        pickables.pickAt(Offset(WIDTH / 2f, HEIGHT / 2f), aim, { true }, VERTEX, EDGE)
        println("A first pick: ${pickables.work.count} steps, all bodies' edges and corners $all")
        assertTrue(pickables.work.count * FIRST_SHARE < all, "a first pick took ${pickables.work.count} steps, all bodies $all")
    }

    /**
     * A pick near a finely drawn round edge measures only the pieces of it near the pointer: each pick near the rim of a
     * bore measured every piece of it.
     */
    @Test
    fun aPickNearARoundEdgeMeasuresOnlyThePiecesNearThePointer() {
        val scene = Scene(listOf(plate(0)))
        val pickables = Pickables(scene).also { runBlocking { it.warm() } }
        val camera = Camera.framing(scene.bodies.single().body.bounds)
        val aim = Aim(scene, Picking(scene).also { it.warm { true } }, camera, WIDTH to HEIGHT, SNAP)
        val rim = pickables.edges.maxOf { it.points.size }
        val most = (0 until WIDTH step FINE).flatMap { x -> (0 until HEIGHT step FINE).map { y -> Offset(x.toFloat(), y.toFloat()) } }
            .filter { pickables.edgesNear(it, aim, { true }, EDGE).isNotEmpty() }
            .maxOf { pixel ->
                val before = pickables.work.count
                pickables.edgesNear(pixel, aim, { true }, EDGE)
                pickables.work.count - before
            }
        println("A pick near an edge: at most $most steps, a rim of $rim points")
        assertTrue(most * PIECES < rim, "a pick near an edge took $most steps, a rim of $rim points")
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
        const val FIRST_SHARE = 5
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
        const val FINE = 20

        // A pick near a round edge, its tree search included, takes fewer steps than this share of the edge's points:
        // 1746 steps for a rim of 771 points when every piece of an edge near the pointer was measured, 357 since.
        const val PIECES = 2
    }
}
