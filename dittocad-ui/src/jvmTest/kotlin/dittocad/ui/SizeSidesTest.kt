package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import dittocad.numbers.Notation
import dittocad.viewport.Annotation
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import dittocad.viewport.Picking
import dittocad.viewport.Projection
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A picked face's sizes are set off outside the part from every side it is seen from (regression case 112): never over
 * it, never on its edge; seen nearly edge-on they go to the side the face looks out of the part; too short to read,
 * they are not drawn.
 */
class SizeSidesTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val values = sample.evaluation.parameters.inScope
    private val picking = Picking(sample.view.shown)
    private val plate = sample.scene.bodies.first { it.id == "F1" }
    private val corners = plate.body.faces.flatMap { face -> face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) } }
        .distinct()
    private val flatFaces = sample.scene.faces.filter { it.body == "F1" && it.face.surface is Plane }
    private val axes = listOf(Vec3.X, -Vec3.X, Vec3.Y, -Vec3.Y, Vec3.Z, -Vec3.Z)

    /** A size as the viewport draws it: its line on the screen, and how far into the part's outline it and its edge are. */
    private class Drawn(val span: Annotation.Span, val line: SpanLine, val setOff: Float, val inside: Float, val edgeInside: Float)

    @Test
    fun seenAlongAnAxisEverySizeIsSetOffItsFullWayAndNeverFurtherOntoThePart() {
        axes.forEach { axis ->
            val camera = sample.view.camera.turnedTo(axis)
            flatFaces.forEach { face ->
                drawn(face, camera).forEach { size ->
                    val name = "${face.face.name.value} ${size.span.text} seen from $axis"
                    assertEquals(GAP_PX, size.setOff, 0.5f, "$name: set off its full way, not onto the edge")
                    assertTrue(size.inside <= maxOf(0f, size.edgeInside) + PIXEL, "$name: set off towards the part, ${size.inside}")
                }
            }
        }
    }

    @Test
    fun aFaceSeenEdgeOnFromBelowOrAboveHasItsSizeOutsideThePartOnEitherSide() {
        // The reported cases: the plate's front picked and seen from below, its back seen from above.
        val front = facing(-Vec3.Y)
        val back = facing(Vec3.Y)
        listOf(front to -Vec3.Z, front to Vec3.Z, back to -Vec3.Z, back to Vec3.Z).forEach { (face, from) ->
            val camera = sample.view.camera.turnedTo(from)
            val width = drawn(face, camera).single { it.span.text.endsWith("70") }
            val out = onScreen(camera, face.face.normalAt(face.face.edges.first().midpoint))
            val towards = (width.line.start - width.line.from).let { it.x * out.x + it.y * out.y }
            assertTrue(towards > 0f, "${face.face.name.value} from $from: set off the way the face looks out of the part")
            assertTrue(width.inside < 0f, "${face.face.name.value} from $from: outside the part, ${width.inside}")
        }
    }

    @Test
    fun nearlyEdgeOnASizeOnThePartsOutlineStaysOffThePart() {
        // A few degrees to twelve off each axis, towards each axis square to it.
        val views = listOf(1.0, 3.0, 6.0, 12.0).flatMap { degrees ->
            val turn = degrees * PI / DEGREES
            axes.flatMap { axis -> axes.filter { abs(it dot axis) < HALF }.map { aside -> axis * cos(turn) + aside * sin(turn) } }
        }
        views.forEach { from ->
            val camera = sample.view.camera.turnedTo(from)
            flatFaces.forEach { face ->
                drawn(face, camera).filter { it.edgeInside <= PIXEL }.forEach { size ->
                    val name = "${face.face.name.value} ${size.span.text} from $from"
                    assertTrue(size.inside <= PIXEL, "$name: over the part by ${size.inside}")
                }
            }
        }
    }

    @Test
    fun inPerspectiveAFaceSeenEdgeOnFromTheEyeIsTakenAsEdgeOnWhereverTheViewLooks() {
        // The eye level with the plate's top, looking down at 15 degrees: the view itself sees the top well, but from
        // the eye the top is a line at the top of the part, and its sizes would lie on it.
        val pitch = 15.0 * PI / DEGREES
        val eye = Vec3(35.0, -150.0, 20.0)
        val facing = Vec3(0.0, -cos(pitch), sin(pitch))
        val camera = Camera(eye - facing * DISTANCE, DISTANCE, atan2(facing.y, facing.x), pitch, projection = Projection.PERSPECTIVE)
        val top = facing(Vec3.Z)
        val sizes = drawn(top, camera)
        assertTrue(sizes.isNotEmpty())
        sizes.filter { it.edgeInside <= PIXEL }.forEach { size ->
            assertEquals(GAP_PX, size.setOff, 0.5f, "${size.span.text}: set off its full way, not along the edge")
            assertTrue(size.inside < 0f, "${size.span.text}: outside the part, ${size.inside}")
        }
    }

    @Test
    fun extensionLinesStartAGapOffTheEdgeAndRunAlongTheFaceOnPastTheLine() {
        // Seen from in front, to the right and above, and from the default view: every flat face's sizes.
        val views = listOf(sample.view.camera) + listOf(Vec3(1.0, -1.0, 1.0), Vec3(-1.0, -2.0, 0.5)).map {
            sample.view.camera.turnedTo(it.normalized())
        }
        views.forEach { camera ->
            val project = projectorOf(camera)
            flatFaces.forEach { face ->
                drawn(face, camera).forEach { size -> checkWitness("${face.face.name.value} ${size.span.text}", size, camera, project) }
            }
        }
    }

    // Each end's extension line: along the face where it is seen face-on, a small gap off the edge, on past the line.
    private fun checkWitness(name: String, size: Drawn, camera: Camera, project: (Vec3) -> Offset?) {
        val witness = assertNotNull(size.line.witness, "$name: extension lines from the face")
        val away = assertNotNull(size.span.away)
        listOf(size.span.from to size.line.from, size.span.to to size.line.to).zip(witness).forEach { (end, line) ->
            val (at, onScreen) = end
            val (near, past) = line
            val along = project(at + away.normalized())!! - onScreen
            val run = past - near
            val cross = abs(along.x * run.y - along.y * run.x) / (along.getDistance() * run.getDistance())
            if (planeSeen(size.span, camera) > FACE_ON) assertTrue(cross < 0.02f, "$name: parallel to the face, $cross")
            val gap = (near - onScreen).getDistance()
            assertTrue(gap in 2f..8f, "$name: a small gap off the edge, $gap px")
            assertTrue(run.getDistance() > (size.line.start - size.line.from).getDistance() - gap, "$name: on past the line")
        }
    }

    // How face-on the plane a size is set off in is seen, 0 edge-on to 1 face-on.
    private fun planeSeen(span: Annotation.Span, camera: Camera): Float {
        val normal = ((span.to - span.from) cross span.away!!).normalized()
        return abs(normal dot sightOf(camera)((span.from + span.to) * 0.5)).toFloat()
    }

    @Test
    fun onlyASizeTooShortOnTheScreenToTellItsEndsApartIsLeftOut() {
        // From the right, the front's width runs straight along the view, and is not drawn.
        val camera = sample.view.camera.turnedTo(Vec3.X)
        val project = projectorOf(camera)
        val along = Annotation.Span(Vec3(0.0, 0.0, 0.0), Vec3(70.0, 0.0, 0.0), -Vec3.Z, "70", -Vec3.Y)
        assertNull(spanLine(along, project, Density(1f), sightOf(camera)))
        // Shorter than its two arrows, a size is still drawn (regression case 150), its arrows pointing in from outside.
        val short = Annotation.Span(Vec3(0.0, 0.0, 0.0), Vec3(0.0, 0.0, 2.0), -Vec3.Y, "2", -Vec3.X)
        val length = project(short.to)!! - project(short.from)!!
        assertTrue(length.getDistance() in MIN_PX..ARROWS_PX, "a 2 mm line is ${length.getDistance()} px here")
        assertNotNull(spanLine(short, project, Density(1f), sightOf(camera)))
        val speck = Annotation.Span(Vec3(0.0, 0.0, 0.0), Vec3(0.0, 0.0, 0.2), -Vec3.Y, "0.2", -Vec3.X)
        assertTrue((project(speck.to)!! - project(speck.from)!!).getDistance() < MIN_PX)
        assertNull(spanLine(speck, project, Density(1f), sightOf(camera)), "its ends a pixel or so apart")
    }

    @Test
    fun aSizeIsDrawnFromEveryAngleItsEndsCanBeToldApartFrom() {
        // However steeply a size is seen, it stays while its ends are apart on the screen: the angle alone hides none.
        val tilts = listOf(3.0, 8.0, 15.0, 25.0, 40.0, 60.0, 80.0).map { it * PI / DEGREES }
        val turns = (0 until 8).map { it * 2 * PI / 8 }
        val views = flatFaces.flatMap { face -> tilts.flatMap { tilt -> turns.map { turn -> Triple(face, tilt, turn) } } }
        for ((face, tilt, turn) in views) {
            val normal = face.face.normalAt(face.face.edges.first().midpoint)
            val side = (if (abs(normal dot Vec3.Z) > 0.9) Vec3.X else Vec3.Z).let { (it - normal * (it dot normal)).normalized() }
            val look = normal * cos(tilt) + (side * cos(turn) + (normal cross side) * sin(turn)) * sin(tilt)
            val camera = sample.view.camera.turnedTo(look)
            val project = projectorOf(camera)
            val apart = sizesOf(face, camera).filter { span ->
                val from = project(span.from) ?: return@filter false
                val to = project(span.to) ?: return@filter false
                (to - from).getDistance() >= MIN_PX + 1f
            }.map { it.text }
            val shown = drawn(face, camera).map { it.span.text }
            assertTrue(shown.containsAll(apart), "seen ${tilt * DEGREES / PI}° off, turned ${turn * DEGREES / PI}°: $apart, drawn $shown")
        }
    }

    @Test
    fun aSizesTextSlidesAlongItsLineOffAHandleAsFarAsTheLineLetsIt() {
        // A handle rising from below through text 40 wide and 10 high, centred on a level line.
        val clear = Clear(listOf(Offset(100f, 130f) to Offset(0f, -1f)), distance = 14f, reach = 44f) { Vec3.Z }
        val placed = clear.along(Offset(100f, 100f), Offset(1f, 0f), limit = 200f, half = 20f, across = 5f)
        assertEquals(100f, placed.y, "along its line")
        assertEquals(20f + 14f, abs(placed.x - 100f), 1e-3f, "just clear of the handle")
        val cramped = clear.along(Offset(100f, 100f), Offset(1f, 0f), limit = 10f, half = 20f, across = 5f)
        assertEquals(Offset(100f, 100f), cramped, "where the line has no room, it stays")
        val aside = clear.along(Offset(100f, 40f), Offset(1f, 0f), limit = 200f, half = 20f, across = 5f)
        assertEquals(Offset(100f, 40f), aside, "a handle that ends short of it moves nothing")
    }

    /** The plate's flat face that looks out of it along [normal]. */
    private fun facing(normal: Vec3): FaceKey = flatFaces.first { (it.face.normalAt(it.face.edges.first().midpoint) dot normal) > 1 - 1e-9 }

    /** The sizes set off beside [face] picked, seen by [camera]: its feature's, or the face's own. */
    private fun sizesOf(face: FaceKey, camera: Camera): List<Annotation.Span> {
        sample.view.camera = camera
        sample.view.select(face)
        val aim = Aim(sample.view.shown, picking, camera, WIDTH to HEIGHT, SNAP)
        val over = overOf(sample, aim)
        val plane = face.face.surface as Plane
        val onFace = { point: Vec3 ->
            abs(plane.signedDistance(point)) <= ON_FACE && face.face.locate(point, Tolerance.DEFAULT) != Containment.OUTSIDE
        }
        val feature = sample.part.features.first { it.id.value == "F1" }
        val driven = drivenSizes(feature, values, camera, onFace, aim::visible, over).map { it.annotation }
        val sizes = driven.ifEmpty { mainSizes(face, over, camera.up, Notation.ON_MODEL).orEmpty() }
        return sizes.filterIsInstance<Annotation.Span>().filter { it.away != null }
    }

    /** Every size the viewport draws set off beside [face] picked, seen by [camera]: its feature's, or the face's own. */
    private fun drawn(face: FaceKey, camera: Camera): List<Drawn> {
        val sizes = sizesOf(face, camera)
        val project = projectorOf(camera)
        val outline = hull(corners.mapNotNull(project))
        return sizes.mapNotNull { span ->
            val line = spanLine(span, project, Density(1f), sightOf(camera)) ?: return@mapNotNull null
            val along = (line.to - line.from) / (line.to - line.from).getDistance()
            val offset = line.start - line.from
            Drawn(
                span,
                line,
                abs(along.x * offset.y - along.y * offset.x),
                inside(outline, (line.start + line.end) / 2f),
                inside(outline, (line.from + line.to) / 2f),
            )
        }
    }

    private fun projectorOf(camera: Camera): (Vec3) -> Offset? =
        { p -> camera.project(p, WIDTH, HEIGHT)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) } }

    /** Which way [direction] points on the screen, y down. */
    private fun onScreen(camera: Camera, direction: Vec3): Offset =
        camera.onScreen(direction).let { Offset(it.x.toFloat(), -it.y.toFloat()) }

    /** The convex outline of [points]. */
    private fun hull(points: List<Offset>): List<Offset> {
        fun cross(o: Offset, a: Offset, b: Offset) = (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
        fun chain(ordered: List<Offset>) = ordered.fold(mutableListOf<Offset>()) { kept, p ->
            while (kept.size >= 2 && cross(kept[kept.size - 2], kept.last(), p) <= 0) kept.removeAt(kept.lastIndex)
            kept.apply { add(p) }
        }
        val sorted = points.sortedWith(compareBy({ it.x }, { it.y }))
        return chain(sorted).dropLast(1) + chain(sorted.reversed()).dropLast(1)
    }

    /** How far inside the convex [outline] [p] is, in pixels; negative outside. */
    private fun inside(outline: List<Offset>, p: Offset): Float = outline.indices.minOf { i ->
        val a = outline[i]
        val e = outline[(i + 1) % outline.size] - a
        (e.x * (p.y - a.y) - e.y * (p.x - a.x)) / e.getDistance()
    }

    private companion object {
        const val WIDTH = 1200
        const val HEIGHT = 760
        const val SNAP = 10f
        const val ON_FACE = 1e-6
        const val DISTANCE = 150.0
        const val DEGREES = 180.0
        const val HALF = 0.5

        // The set-off and the shortest line drawn, in pixels at a density of one; how near counts as on a line.
        const val GAP_PX = 28f
        const val MIN_PX = 4f
        const val ARROWS_PX = 20f
        const val PIXEL = 1f
        const val FACE_ON = 0.9f
    }
}
