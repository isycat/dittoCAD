package dittocad.viewport

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The camera, and picking through it: what a view shows where, in perspective and parallel, turned and locked to a
 * face; and the face a ray picks against the reference rasterizer's depth buffer.
 */
class CameraViewTest {
    private val block: Body = Solids.box(Vec3(30.0, 30.0, 30.0), "block").orThrow()
    private val rod: Body = Solids.cylinder(8.0, 60.0, "rod", Frame(Vec3(15.0, 15.0, -15.0), Vec3.X, Vec3.Y)).orThrow()

    private fun scene(vararg bodies: Pair<String, Body>) = Scene(
        bodies.map { (id, body) -> SceneBody(id, body, Tessellator(0.05).mesh(body).orThrow(), Rgb(150, 160, 175)) },
    )

    private val width = 200
    private val height = 150

    private fun cameras(scene: Scene): List<Camera> {
        val bounds = scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) }
        return listOf(
            Camera.framing(bounds),
            Camera.framing(bounds, yaw = 2.2, pitch = -0.6),
            Camera.framing(bounds, yaw = 0.3, pitch = 1.2),
            Camera.framing(bounds, yaw = -PI / 2, pitch = 0.02),
            Camera.framing(bounds).let { it.copy(distance = it.distance * 0.45) },
        ).flatMap { camera ->
            // Each in perspective and parallel; the last parallel one with its eye inside the scene, which a parallel
            // view shows all the same.
            listOf(camera.copy(projection = Projection.PERSPECTIVE), camera.copy(projection = Projection.ORTHOGRAPHIC))
        } + Camera.framing(bounds, projection = Projection.ORTHOGRAPHIC).let { it.copy(distance = it.distance * 0.1) }
    }

    @Test
    fun pickingFindsTheFaceTheDepthBufferShowsButAtBoundaries() {
        val scene = scene("block" to block, "rod" to rod)
        val picking = Picking(scene)
        cameras(scene).forEach { camera ->
            val reference = Rasterizer().render(scene, camera, width, height)
            pixels(step = 3).forEach { (x, y) ->
                val picked = picking.faceAt(camera.ray(x + 0.5, y + 0.5, width, height))
                assertTrue(
                    picked == scene.keyOf(reference.idAt(x, y)) || onBoundary(reference, x, y),
                    "$camera: pixel ($x, $y) picks $picked where the depth buffer shows ${scene.keyOf(reference.idAt(x, y))}",
                )
            }
        }
    }

    /** Every [step]th pixel of the image but its border, row by row. */
    private fun pixels(step: Int): List<Pair<Int, Int>> =
        (1 until height - 1 step step).flatMap { y -> (1 until width - 1 step step).map { x -> x to y } }

    /** Whether pixel ([x], [y]) is within a pixel of a place where [frame] changes face. */
    private fun onBoundary(frame: RenderedFrame, x: Int, y: Int): Boolean =
        (-1..1).flatMap { dy -> (-1..1).map { dx -> frame.idAt(x + dx, y + dy) } }.toSet().size > 1

    @Test
    fun aParallelViewDrawsEqualEdgesEquallyLongWhateverTheirDepth() {
        val camera = Camera.framing(block.bounds, projection = Projection.ORTHOGRAPHIC)
        fun onScreen(from: Vec3, to: Vec3): Double {
            val (a, b) = listOf(from, to).map { checkNotNull(camera.project(it, width, height)).pixel }
            return (b - a).length
        }
        val near = onScreen(Vec3(0.0, 0.0, 30.0), Vec3(30.0, 0.0, 30.0))
        val far = onScreen(Vec3(0.0, 30.0, 0.0), Vec3(30.0, 30.0, 0.0))
        assertEquals(near, far, 1e-9, "a parallel view draws the box's near and far edges the same length")
        val perspective = camera.copy(projection = Projection.PERSPECTIVE)
        val nearer = listOf(Vec3(0.0, 0.0, 30.0), Vec3(30.0, 0.0, 30.0)).map { checkNotNull(perspective.project(it, width, height)).pixel }
        val target = listOf(block.bounds.center, block.bounds.center + perspective.right * 30.0).map {
            checkNotNull(perspective.project(it, width, height)).pixel
        }
        val parallel = listOf(block.bounds.center, block.bounds.center + camera.right * 30.0).map {
            checkNotNull(camera.project(it, width, height)).pixel
        }
        assertEquals((target[1] - target[0]).length, (parallel[1] - parallel[0]).length, 1e-9, "both show the target the same size")
        assertTrue((nearer[1] - nearer[0]).length != near, "perspective draws the near edge longer than a parallel view")
    }

    @Test
    fun aViewTurnedAboutAPointKeepsThatPointWhereItIsOnTheScreen() {
        listOf(Projection.PERSPECTIVE, Projection.ORTHOGRAPHIC).forEach { projection ->
            val camera = Camera.framing(block.bounds, projection = projection)
            val pivot = Vec3(30.0, 0.0, 30.0)
            val before = checkNotNull(camera.project(pivot, width, height)).pixel
            val turned = camera.orbitedAbout(pivot, 0.4, -0.3)
            val after = checkNotNull(turned.project(pivot, width, height)).pixel
            assertEquals(before.x, after.x, 1e-9, "$projection")
            assertEquals(before.y, after.y, 1e-9, "$projection")
            assertEquals(camera.yaw + 0.4, turned.yaw, 1e-12)
            assertEquals(camera.distance, turned.distance, 1e-12)
        }
    }

    @Test
    fun perspectiveWithOrthoFacesIsParallelOnlyLookingStraightAlongAnAxis() {
        val camera = Camera.framing(block.bounds)
        assertEquals(Projection.PERSPECTIVE_WITH_ORTHO_FACES, camera.projection, "the default")
        assertTrue(!camera.orthographic, "in perspective from the front-right, above")
        listOf(Vec3.X, Vec3.Y, Vec3.Z, -Vec3.X, -Vec3.Y, -Vec3.Z).forEach { face ->
            assertTrue(camera.turnedTo(face).orthographic, "parallel looking from $face")
        }
        assertTrue(!camera.turnedTo(Vec3(1.0, 1.0, 0.0)).orthographic, "in perspective from an edge of the view cube")
        assertTrue(!camera.turnedTo(Vec3.Z).orbited(0.0, -0.01).orthographic, "in perspective once turned off the face")
        // Orbited until it looks straight down, it stays in perspective unless asked otherwise.
        val overhead = camera.orbited(0.0, Camera.MAX_PITCH)
        assertTrue(!overhead.orthographic, "orbiting face-on keeps perspective")
        assertTrue(overhead.copy(orthoWhenFaceOn = true).orthographic, "unless the option says so")
    }

    @Test
    fun orbitingWithinTheLockAngleOfAFaceLocksTheViewToItAboutThePivot() {
        val degree = PI / 180
        val front = Camera.framing(block.bounds).turnedTo(-Vec3.Y)
        val pivot = Vec3(10.0, 5.0, 3.0)
        val near = front.orbitedAbout(pivot, 3 * degree, -2 * degree).copy(orthoWhenFaceOn = true, faceOnWithin = 5 * degree)
        assertTrue(!near.orthographic, "a few degrees off the front, it is in perspective")
        val locked = near.lockedAbout(pivot)
        assertTrue(locked.orthographic, "locked, it looks straight along the axis and is parallel")
        assertEquals(0.0, (locked.facing - (-Vec3.Y)).length, 1e-12, "along the axis it was nearest")
        // Seen in perspective still, the pivot is where it was on the screen.
        val before = checkNotNull(near.project(pivot, width, height)).pixel
        val after = checkNotNull(locked.copy(orthoWhenFaceOn = false).project(pivot, width, height)).pixel
        assertEquals(0.0, (after - before).length, 1e-6, "the pivot stays put")
        val far = front.orbited(7 * degree, 0.0).copy(orthoWhenFaceOn = true, faceOnWithin = 5 * degree)
        assertEquals(far, far.lockedAbout(pivot), "further off than the angle, nothing locks")
        assertEquals(near.copy(orthoWhenFaceOn = false), near.copy(orthoWhenFaceOn = false).lockedAbout(pivot), "nor without the option")
        val above = front.orbited(0.4, Camera.MAX_PITCH - 4 * degree).copy(orthoWhenFaceOn = true, faceOnWithin = 5 * degree)
        assertTrue(above.lockedAbout(pivot).orthographic, "looking nearly straight down locks to the top")
    }

    @Test
    fun gridDistanceUpdatesOnZoomAndFitAndStaysSteadyOnTurnPanLookAndLock() {
        val degree = PI / 180
        val framed = Camera.framing(block.bounds)
        assertEquals(framed.distance, framed.gridDistance, 1e-12, "framing sets gridDistance")
        val pivot = Vec3(10.0, 5.0, 25.0)
        assertEquals(framed.gridDistance, framed.orbited(0.4, -0.3).gridDistance, 1e-12, "orbited")
        assertEquals(framed.gridDistance, framed.orbitedAbout(pivot, 0.4, -0.3).gridDistance, 1e-12, "orbitedAbout")
        assertEquals(framed.gridDistance, framed.panned(40.0, -25.0, height).gridDistance, 1e-12, "panned")
        assertEquals(framed.gridDistance, framed.turnedTo(-Vec3.Y).gridDistance, 1e-12, "turnedTo")
        val looked = framed.lookingAt(framed.eye + (framed.target - framed.eye) * 0.4)
        assertEquals(framed.gridDistance, looked.gridDistance, 1e-12, "lookingAt")
        val near = framed.turnedTo(-Vec3.Y).orbitedAbout(pivot, 2 * degree, -2 * degree)
            .copy(orthoWhenFaceOn = true, faceOnWithin = 5 * degree)
        assertEquals(near.gridDistance, near.lockedAbout(pivot).gridDistance, 1e-12, "lockedAbout")
        val zoomed = framed.zoomed(0.5, width / 2.0, height / 2.0, width, height)
        assertEquals(framed.gridDistance * 0.5, zoomed.gridDistance, 1e-12, "zoomed")
        val turned = framed.flown(SixAxis(rz = 0.5, tx = 0.3), 0.1, pivot)
        assertEquals(framed.gridDistance, turned.gridDistance, 1e-12, "flown turn/pan")
        assertTrue(framed.flown(SixAxis(ty = -0.5), 0.1, pivot).gridDistance < framed.gridDistance, "flown zoom in")
        assertTrue(framed.flown(SixAxis(ty = 0.5), 0.1, pivot).gridDistance > framed.gridDistance, "flown zoom out")
    }
}
