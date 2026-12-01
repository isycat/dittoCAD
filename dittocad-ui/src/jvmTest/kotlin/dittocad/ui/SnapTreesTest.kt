package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.mesh.movedTo
import dittocad.kernel.topology.transformed
import dittocad.viewport.Camera
import dittocad.viewport.Picking
import dittocad.viewport.Projection
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import kotlin.math.round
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
        val places = scene.corners.size + scene.midpoints.size + scene.centres.size
        val all = places + scene.segments.size
        println("a turned view's first snap looked at $looked nodes, of $places places and ${scene.segments.size} pieces")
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

    // Every place of the scene, as the scene lists them, and what it is.
    private val everyPlace = listOf(scene.corners to Snapped.VERTEX, scene.midpoints to Snapped.MIDPOINT, scene.centres to Snapped.CENTRE)
        .flatMap { (places, on) -> places.map { (body, at) -> Triple(body, at, on) } }

    /** Every vertex and edge within reach of [pixel] as [camera] draws them is among those [snaps] asks after. */
    private fun checkAt(pixel: Offset, camera: Camera, aim: Aim, snaps: SnapTrees) {
        val places = snaps.placesNear(aim, pixel, REACH).toSet()
        everyPlace.filter { within(camera, it.second, pixel) }
            .forEach { assertTrue(it in places, "place $it within reach of $pixel, $camera") }
        val pieces = snaps.segmentsNear(aim, pixel, REACH).toSet()
        val ray = camera.ray(pixel.x.toDouble(), pixel.y.toDouble(), WIDTH, HEIGHT)
        scene.segments.filter { (_, ends) ->
            closestToRay(ends.first, ends.second, ray.origin, ray.direction)?.let { within(camera, it, pixel) } == true
        }.forEach { assertTrue(it in pieces, "piece $it within reach of $pixel, $camera") }
    }

    /**
     * Warmed off the window's thread, every body's places are found there, and the pointer's looks over the whole view
     * find none: a body first aimed at made its places mid-hover, 76 to 109 ms on the RC buggy (PC, 2026-11-26).
     */
    @Test
    fun warmedEveryBodysPlacesAreMadeAndALookFindsNone() {
        val snaps = SnapTrees(scene)
        snaps.warm { true }
        assertEquals(scene.bodies.size.toLong(), snaps.found.count, "each body's places found once, warming")
        val aim = Aim(scene, picking, framed, WIDTH to HEIGHT, REACH, snaps)
        (0 until WIDTH step STEP).forEach { x -> snaps.placesNear(aim, Offset(x.toFloat(), HEIGHT / 2f), WIDTH.toFloat()) }
        assertEquals(scene.bodies.size.toLong(), snaps.found.count, "none found again by the pointer's looks")
        var asked = 0
        val stopped = SnapTrees(scene).also { it.warm { asked++ < 1 } }
        assertEquals(1L, stopped.found.count, "warming stops when told")
    }

    /**
     * An edit of one body finds the places and pieces of that body alone: every other body's trees are the scene's
     * before, kept while it is drawn by the same mesh, and what is near the pointer is what the scene's own lists hold.
     */
    @Test
    fun anEditOfOneBodyFindsThatBodysPlacesAlone() {
        val first = SnapTrees(scene)
        val aim = { snaps: SnapTrees, shown: Scene -> Aim(shown, Picking(shown), framed, WIDTH to HEIGHT, REACH, snaps) }
        val middle = Offset(WIDTH / 2f, HEIGHT / 2f)
        // Every body's asked once, as a look over the whole view asks.
        (0 until WIDTH step STEP).forEach { x -> first.placesNear(aim(first, scene), Offset(x.toFloat(), HEIGHT / 2f), WIDTH.toFloat()) }
        assertEquals(scene.bodies.size.toLong(), first.found.count, "each body's places found once")
        var before = first
        repeat(EDITS) { step ->
            val changed = Solids.box(Vec3(20.0, 14.0, 9.0 + step), "b0").orThrow()
            val body = SceneBody("body0", changed, Tessellator(CHORD).mesh(changed).orThrow(), Rgb(150, 160, 175))
            val edited = Scene(listOf(body) + scene.bodies.drop(1))
            val next = SnapTrees(edited, before)
            next.placesNear(aim(next, edited), middle, WIDTH.toFloat())
            assertEquals(1L, next.found.count, "the edited body's places alone found at step $step")
            before = next
        }
    }

    /**
     * A volume drawn in many places has its places, pieces and trees found once, in its own frame, and each place reads
     * them moved: no copy of them is made for a place. What the pointer finds near it is what a copy made for each place
     * finds.
     */
    @Test
    fun aVolumePlacedManyTimesHasItsSnapsFoundOnce() {
        val source = Solids.cylinder(7.0, 12.0, "c").orThrow()
        val mesh = Tessellator(CHORD).mesh(source).orThrow()
        val shared = Scene(
            (0 until GRID * GRID).map { index ->
                val at = Transform.translation(Vec3((index % GRID) * PITCH, (index / GRID) * PITCH, 0.0)) after
                    Transform.rotation(Vec3(1.0, 1.0, 0.0), index * TILT)
                val body = source.transformed(at)
                SceneBody("copy$index", body, mesh.movedTo(body, source, at), Rgb(150, 160, 175))
            },
        )
        // Each place's own copy of the moved mesh, as each place's snaps were found before.
        val copied = Scene(shared.bodies.map { SceneBody(it.id, it.body, BodyMesh(it.mesh.faces, it.mesh.edges), it.color) })
        val once = SnapTrees(shared).also { it.warm { true } }
        assertEquals(1L, once.found.count, "the volume's snaps found once for ${shared.bodies.size} places")
        val each = SnapTrees(copied).also { it.warm { true } }
        assertEquals(shared.bodies.size.toLong(), each.found.count, "a copy's for each place")
        val near = Picking(shared)
        for (camera in cameras) {
            val aimed = Aim(shared, near, camera, WIDTH to HEIGHT, REACH, once)
            val copiedAim = Aim(copied, near, camera, WIDTH to HEIGHT, REACH, each)
            (0 until WIDTH step STEP * 2).forEach { x ->
                (0 until HEIGHT step STEP * 2).forEach { y ->
                    sameNear(
                        Offset(x.toFloat(), y.toFloat()),
                        camera,
                        once to aimed,
                        each to copiedAim,
                    )
                }
            }
        }
    }

    /** What [shared] finds within reach of [pixel] is what [copied] finds, places and pieces. */
    private fun sameNear(pixel: Offset, camera: Camera, shared: Pair<SnapTrees, Aim>, copied: Pair<SnapTrees, Aim>) {
        // Within reach by a margin: what lies on its edge may be found by one and not the other in the last bits.
        val placeWithin = { spot: SnapSpot -> pixelsFrom(camera, spot.second, pixel)?.let { it < REACH - MARGIN } == true }
        val ray = camera.ray(pixel.x.toDouble(), pixel.y.toDouble(), WIDTH, HEIGHT)
        val pieceWithin = { piece: SnapEdgePiece ->
            closestToRay(piece.second.first, piece.second.second, ray.origin, ray.direction)
                ?.let { pixelsFrom(camera, it, pixel) }?.let { it < REACH - MARGIN } == true
        }
        assertEquals(
            copied.first.placesNear(copied.second, pixel, REACH).filter(placeWithin).map(::rounded).sorted(),
            shared.first.placesNear(shared.second, pixel, REACH).filter(placeWithin).map(::rounded).sorted(),
            "places at $pixel, $camera",
        )
        assertEquals(
            copied.first.segmentsNear(copied.second, pixel, REACH).filter(pieceWithin).map(::roundedPiece).sorted(),
            shared.first.segmentsNear(shared.second, pixel, REACH).filter(pieceWithin).map(::roundedPiece).sorted(),
            "pieces at $pixel, $camera",
        )
    }

    // A place as text to a millionth of a millimetre: a midpoint of moved corners and a moved midpoint differ in last bits.
    private fun rounded(spot: SnapSpot) = "${spot.first} ${spot.third} ${text(spot.second)}"

    private fun roundedPiece(piece: SnapEdgePiece) = "${piece.first} ${text(piece.second.first)} ${text(piece.second.second)}"

    private fun text(at: Vec3) = listOf(at.x, at.y, at.z).joinToString { "%.6f".format(round(it * MILLION) / MILLION + 0.0) }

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
        const val EDITS = 3
        const val TILT = 0.4
        const val MARGIN = 0.01f
        const val MILLION = 1e6
    }
}
