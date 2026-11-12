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
 * every edge). What the screen index answers holds everything within reach, however the camera looks: from afar, from
 * the side, and from so near that edges reach behind the eye.
 */
class ScreenIndexTest {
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
    fun everyVertexAndEdgeWithinReachIsAskedAfter() {
        val corners = pickables.vertices.keys.map { it.vertex.position }
        for (camera in cameras) {
            val index = ScreenIndex(Aim(scene, picking, camera, WIDTH to HEIGHT, REACH), corners, pickables.edges.map { it.points })
            val pixels = (0 until WIDTH step STEP).flatMap { x -> (0 until HEIGHT step STEP).map { y -> Offset(x.toFloat(), y.toFloat()) } }
            pixels.forEach { pixel -> checkAt(pixel, camera, index, corners) }
        }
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
    private fun checkAt(pixel: Offset, camera: Camera, index: ScreenIndex, corners: List<Vec3>) {
        val vertices = index.verticesNear(pixel, REACH).toSet()
        corners.indices.filter { within(camera, corners[it], pixel) }
            .forEach { assertTrue(it in vertices, "vertex $it within reach of $pixel, $camera") }
        val edges = index.edgesNear(pixel, REACH).toSet()
        val ray = camera.ray(pixel.x.toDouble(), pixel.y.toDouble(), WIDTH, HEIGHT)
        pickables.edges.indices.filter { edge ->
            pickables.edges[edge].points.zipWithNext().any { (a, b) ->
                closestToRay(a, b, ray.origin, ray.direction)?.let { within(camera, it, pixel) } == true
            }
        }.forEach { assertTrue(it in edges, "edge $it within reach of $pixel, $camera") }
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
    }
}
