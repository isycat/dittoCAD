package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.transformed
import dittocad.viewport.Camera
import dittocad.viewport.Picking
import dittocad.viewport.Projection
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The pointer asks after only what is drawn near it (the Wabeco lag: each move measured every vertex and every piece of
 * every edge). What the scene's snap trees answer holds everything within reach, however the camera looks: from afar,
 * from the side, and from so near that edges reach behind the eye; and they are made once for the scene, whatever the
 * camera does.
 */
class SnapTreesTest {
    private val scene = Scene(
        (0 until GRID * GRID).map { index ->
            val at = Transform.translation(Vec3((index % GRID) * PITCH, (index / GRID) * PITCH, 0.0))
            val body = (if (index % 2 == 0) Solids.box(Vec3(20.0, 14.0, 9.0), "b$index") else Solids.cylinder(7.0, 12.0, "c$index"))
                .orThrow().transformed(at)
            SceneBody("body$index", body, Tessellator(CHORD).mesh(body).orThrow(), Rgb(150, 160, 175))
        },
    )
    private val picking = Picking(scene)
    private val pickables = Pickables(scene)
    private val framed = Camera.framing(scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })

    private val cameras = listOf(
        framed,
        Camera.framing(scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) }, yaw = 2.2, pitch = -0.4),
        framed.copy(target = Vec3(30.0, 30.0, 5.0), distance = 12.0, projection = Projection.PERSPECTIVE),
    )

    @Test
    fun everyPlaceAndPieceWithinReachIsAskedAfter() {
        val snaps = SnapTrees(scene)
        for (camera in cameras) {
            val aim = Aim(scene, picking, camera, WIDTH to HEIGHT, REACH, snaps)
            val pixels = (0 until WIDTH step STEP).flatMap { x -> (0 until HEIGHT step STEP).map { y -> Offset(x.toFloat(), y.toFloat()) } }
            pixels.forEach { pixel -> checkAt(pixel, camera, aim, snaps) }
        }
    }

    /**
     * Turning the view makes nothing again: a camera's first look near the pointer walks the trees made for the scene,
     * a few nodes, never every place and piece of the model put on the screen (the RC buggy's first hover after a turn).
     */
    @Test
    fun aTurnedViewLooksUpWhatIsNearThePointerInTheTreesKept() {
        val snaps = SnapTrees(scene)
        val middle = Offset(WIDTH / 2f, HEIGHT / 2f)
        Aim(scene, picking, framed, WIDTH to HEIGHT, REACH, snaps).snapAt(middle) { true }
        val before = snaps.work.count
        repeat(TURNS) { turn ->
            val turned = framed.copy(yaw = framed.yaw + turn * 0.05)
            Aim(scene, picking, turned, WIDTH to HEIGHT, REACH, snaps).snapAt(middle) { true }
        }
        val looked = (snaps.work.count - before) / TURNS
        val all = snaps.places.size + snaps.segments.size
        println("a turned view's first snap looked at $looked nodes, of ${snaps.places.size} places and ${snaps.segments.size} pieces")
        assertTrue(looked * 10 < all, "$looked nodes a look, of $all places and pieces")
    }

    /**
     * The corners and edges the pointer is over, found from trees that hold for every view, are exactly those found by
     * measuring every corner and every piece of every edge (orthographic included, where reach is the same everywhere).
     */
    @Test
    fun picksNearThePointerAreThoseMeasuringEverythingFinds() {
        val views = cameras + framed.copy(projection = Projection.ORTHOGRAPHIC)
        for (camera in views) {
            val aim = Aim(scene, picking, camera, WIDTH to HEIGHT, REACH)
            for (x in 0 until WIDTH step STEP * 2) {
                for (y in 0 until HEIGHT step STEP * 2) {
                    val pixel = Offset(x.toFloat(), y.toFloat())
                    val vertices = pickables.vertices.keys.filter {
                        within(camera, it.vertex.position, pixel) && aim.visible(it.vertex.position)
                    }
                    val found = pickables.verticesNear(pixel, aim, { true }, REACH)
                    assertEquals(vertices.toSet(), found.toSet(), "corners at $pixel, $camera")
                }
            }
        }
    }

    /** Every vertex and edge within reach of [pixel] as [camera] draws them is among those [index] asks after. */
    private fun checkAt(pixel: Offset, camera: Camera, aim: Aim, snaps: SnapTrees) {
        val places = snaps.placesNear(aim, pixel, REACH).toSet()
        snaps.places.indices.filter { within(camera, snaps.places[it].second, pixel) }
            .forEach { assertTrue(it in places, "place $it within reach of $pixel, $camera") }
        val pieces = snaps.segmentsNear(aim, pixel, REACH).toSet()
        val ray = camera.ray(pixel.x.toDouble(), pixel.y.toDouble(), WIDTH, HEIGHT)
        snaps.segments.indices.filter { piece ->
            val (a, b) = snaps.segments[piece].second
            closestToRay(a, b, ray.origin, ray.direction)?.let { within(camera, it, pixel) } == true
        }.forEach { assertTrue(it in pieces, "piece $it within reach of $pixel, $camera") }
    }

    private fun within(camera: Camera, point: Vec3, pixel: Offset): Boolean = pixelsFrom(camera, point, pixel)?.let { it <= REACH } == true

    private fun pixelsFrom(camera: Camera, point: Vec3, pixel: Offset): Float? =
        camera.project(point, WIDTH, HEIGHT)?.pixel?.let { (Offset(it.x.toFloat(), it.y.toFloat()) - pixel).getDistance() }

    private companion object {
        const val GRID = 4
        const val PITCH = 30.0
        const val CHORD = 0.05
        const val WIDTH = 480
        const val HEIGHT = 320
        const val STEP = 9
        const val REACH = 8f
        const val TURNS = 10
    }
}
