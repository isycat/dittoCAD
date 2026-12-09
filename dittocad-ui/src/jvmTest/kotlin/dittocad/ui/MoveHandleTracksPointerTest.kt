package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.viewport.Projection
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The move handle dragged in a view in perspective: the point of an arrow taken stays under the pointer along the
 * arrow's line, however far the arrow runs away from the eye; the point
 * of a square taken stays under the pointer on the square's plane; and a pointer gone past where the plane or the line
 * meets the horizon leaves the move where it was, never flung to the far side of the eye.
 */
@OptIn(ExperimentalTestApi::class)
class MoveHandleTracksPointerTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val plate = BodyId("F1")

    private fun middle() = sample.evaluation.bodies.getValue(plate).bounds.let { (it.min + it.max) * 0.5 }

    private fun ComposeUiTest.view() = onNodeWithContentDescription("model view")

    private fun ComposeUiTest.size() = view().fetchSemanticsNode().size

    /** Where [point] is in the model view, in its pixels. */
    private fun ComposeUiTest.pixel(point: Vec3): Offset {
        val at = assertNotNull(sample.view.camera.project(point, size().width, size().height)).pixel
        return Offset(at.x.toFloat(), at.y.toFloat())
    }

    /** Where handle [name]'s grip is in the model view, in its pixels. */
    private fun ComposeUiTest.gripOf(name: String): Offset {
        val grip = onNodeWithTag("$DRAG_HANDLE:$name").fetchSemanticsNode().boundsInRoot.center
        return grip - view().fetchSemanticsNode().boundsInRoot.topLeft
    }

    /** Opens the plate's move tool in a perspective view looking from [from], its X arrow running away from the eye. */
    private fun ComposeUiTest.opened(from: Vec3) {
        sample.view.camera = sample.view.camera.copy(projection = Projection.PERSPECTIVE).turnedTo(from)
        sample.view.select(Selection.Body(plate))
        sample.openMove(ToolHandle.MOVE)
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
    }

    @Test
    fun anArrowsPointStaysUnderThePointerAlongItsLine() = uiTest {
        opened(Vec3(1.0, -0.45, 0.35))
        val start = middle()
        val from = gripOf(HandleName.LOCATION[0])
        // The point of the arrow's line nearest where it is pressed, and points along the line, toward and away from
        // the eye, where the pointer then goes.
        val ray = sample.view.camera.ray(from.x.toDouble(), from.y.toDouble(), size().width, size().height)
        val (across, from0) = (ray.direction dot Vec3.X) to (ray.origin - start)
        val along = ((from0 dot Vec3.X) - across * (from0 dot ray.direction)) / (1 - across * across)
        val taken = start + Vec3.X * along
        val reaches = listOf(15.0, 40.0, -30.0, 60.0, 110.0)
        view().performMouseInput {
            moveTo(from)
            press()
            for (reach in reaches) moveTo(pixel(taken + Vec3.X * reach), delayMillis = 16)
        }
        waitForIdle()
        val moved = middle() - start
        val now = pixel(taken + moved)
        val pointer = pixel(taken + Vec3.X * reaches.last())
        view().performMouseInput { release() }
        assertTrue(moved.y == 0.0 && moved.z == 0.0, "only along X: $moved")
        assertTrue((now - pointer).getDistance() <= NEAR_PIXELS, "the point taken is under the pointer: $now, not $pointer ($moved)")
    }

    @Test
    fun aSquaresPointStaysUnderThePointerOnItsPlane() = uiTest {
        opened(Vec3(1.0, -0.6, 0.6))
        val start = middle()
        val from = gripOf(HandleName.MOVE_IN[2])
        val ray = sample.view.camera.ray(from.x.toDouble(), from.y.toDouble(), size().width, size().height)
        val taken = ray.origin + ray.direction * (((start - ray.origin) dot Vec3.Z) / (ray.direction dot Vec3.Z))
        val to = taken + Vec3(-40.0, 25.0, 0.0)
        view().performMouseInput {
            moveTo(from)
            press()
            repeat(6) { moveTo(from + (pixel(to) - from) * ((it + 1) / 6f), delayMillis = 16) }
        }
        waitForIdle()
        val moved = middle() - start
        val now = pixel(taken + moved)
        view().performMouseInput { release() }
        assertTrue(moved.z == 0.0, "only across XY: $moved")
        assertTrue((now - pixel(to)).getDistance() <= NEAR_PIXELS, "the point taken is under the pointer: $now, not ${pixel(to)}")
    }

    @Test
    fun aPointerPastTheHorizonLeavesTheMoveWhereItWas() = uiTest {
        opened(Vec3(1.0, -0.6, 0.35))
        val start = middle()
        val from = gripOf(HandleName.MOVE_IN[2])
        val horizon = assertNotNull(pixel(start + Vec3(-1e7, 6e6, 0.0))).y
        view().performMouseInput {
            moveTo(from)
            press()
            moveTo(Offset(from.x, (from.y + horizon) / 2), delayMillis = 16)
        }
        waitForIdle()
        val before = middle()
        view().performMouseInput {
            moveTo(Offset(from.x, horizon - 60f), delayMillis = 16)
        }
        waitForIdle()
        val after = middle()
        view().performMouseInput { release() }
        assertTrue(after.isFinite && after.distanceTo(start) < 1e5, "never flung behind the eye: ${after - start}")
        assertTrue(after == before, "past the horizon it stays where it was: ${after - before}")
    }

    @Test
    fun whereTwoSquaresOverlapThePressTakesTheOneNearerTheEye() = uiTest {
        opened(Vec3(1.0, 0.9, 1.1))
        val start = middle()
        val (width, height) = size().width to size().height
        val arrows = checkNotNull(handlesShown(sample)).second.filter { it.gizmoAxis != null && !it.ring }.associateBy { it.gizmoAxis!! }
        fun inside(point: Offset, polygon: List<Offset>) = polygon.indices.map { i ->
            val (a, b) = polygon[i] to polygon[(i + 1) % polygon.size]
            (b.x - a.x) * (point.y - a.y) - (b.y - a.y) * (point.x - a.x)
        }.let { sides -> sides.all { it > 0 } || sides.all { it < 0 } }
        fun away(point: Offset, normal: Int): Double {
            val ray = sample.view.camera.ray(point.x.toDouble(), point.y.toDouble(), width, height)
            val n = arrows.getValue(normal).direction.normalized()
            return ((start - ray.origin) dot n) / (ray.direction dot n)
        }

        /** A pixel on two squares at once, as the view looks from [from], clear of their corners; null where none is. */
        fun overlapFrom(from: Vec3): Pair<Offset, List<Int>>? {
            sample.view.camera = sample.view.camera.turnedTo(from)
            val camera = sample.view.camera
            val reach = gizmoReach(arrows.getValue(0), camera, width, height, with(density) { GIZMO_LENGTH.toPx() }) ?: return null
            val squares = (0..2).associateWith { normal ->
                val (u, v) = listOf((normal + 1) % 3, (normal + 2) % 3).sorted().map { arrows.getValue(it).direction.normalized() * reach }
                listOf(SQUARE_FROM to SQUARE_FROM, SQUARE_TO to SQUARE_FROM, SQUARE_TO to SQUARE_TO, SQUARE_FROM to SQUARE_TO)
                    .map { (a, b) -> pixel(start + u * a + v * b) }
            }
            return (0 until width).asSequence().flatMap { x -> (0 until height).asSequence().map { y -> Offset(x.toFloat(), y.toFloat()) } }
                .mapNotNull { point ->
                    squares.filterValues { inside(point, it) }.keys.takeIf { it.size == 2 }?.let { point to it.toList() }
                }
                .firstOrNull { (point, pair) ->
                    pair.all { squares.getValue(it).all { corner -> (corner - point).getDistance() > 3f } } &&
                        kotlin.math.abs(away(point, pair[0]) - away(point, pair[1])) > 0.5
                }
        }
        // From below, the XY square, last of the three, is nearer the eye than the two it covers.
        val views = listOf(Vec3(0.5, 0.4, -1.0), Vec3(-0.3, 0.6, -1.0), Vec3(0.6, -0.3, -1.0), Vec3(-1.0, -0.2, 0.6))
        val (at, pair) = assertNotNull(views.firstNotNullOfOrNull(::overlapFrom), "two squares overlap in one of the views")
        waitForIdle()
        val nearer = pair.minBy { away(at, it) }
        val farther = pair.single { it != nearer }
        view().performMouseInput {
            moveTo(at)
            press()
            repeat(4) { moveBy(Offset(-12f, 9f), delayMillis = 16) }
        }
        waitForIdle()
        val moved = middle() - start
        view().performMouseInput { release() }
        fun along(normal: Int) = moved dot arrows.getValue(normal).direction.normalized()
        assertTrue(kotlin.math.abs(along(nearer)) < 1e-9, "the square nearer the eye, across $nearer, moves it: $moved")
        assertTrue(moved.length > 1.0, "it moves, not the square behind it across $farther: $moved")
    }

    private companion object {
        const val NEAR_PIXELS = 2.5f
    }
}
