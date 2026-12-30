package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import com.isycat.compose.ditto.SketchHandle
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.lifted
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The handle of what is picked in an open sketch: a bar on the middle of one edge, along it; four arrows at the middle
 * of several things; none for a point alone, while a tool draws, or where nothing picked can move. Dragging it moves
 * every picked point together, as far as the constraints let them, one edit to undo; Escape takes the drag back.
 */
class SketchChosenHandleTest {
    private val camera = Camera(Vec3.ZERO, VIEW_DISTANCE, -PI / 2, PI / 2)
    private val size = SIDE to SIDE
    private lateinit var session: Session
    private var opened: FeatureId? = null
    private val feature: FeatureId get() = checkNotNull(opened)

    /** A level line from (0, 0) to (40, 0) and an upright one from (60, 0) to (60, 30), the sketch open. */
    private fun opened(constraints: (List<SketchPointId>) -> List<SketchConstraint> = { emptyList() }) {
        var sketch = SketchDefinition()
        val ids = listOf(Vec2(0.0, 0.0), Vec2(LINE, 0.0), Vec2(UPRIGHT_X, 0.0), Vec2(UPRIGHT_X, UPRIGHT)).map { at ->
            sketch.addingPoint(at.x, at.y).let { (next, id) ->
                sketch = next
                id
            }
        }
        sketch = sketch.addingCurve { SketchCurve.Line(it, ids[0], ids[1]) }.first
        sketch = sketch.addingCurve { SketchCurve.Line(it, ids[2], ids[3]) }.first
        sketch = sketch.copy(constraints = constraints(ids))
        val (part, id) = Part().adding("sketch", SketchFeature(sketch))
        session = Session(part, "sketch")
        opened = id
        session.view.camera = camera
        session.view.sketch.open(id)
    }

    private fun definition() = (session.part.feature(feature).definition as SketchFeature).sketch

    private fun solved() = session.evaluation.sketches.getValue(feature)

    private fun lines() = definition().curves.map { SketchItem.Curve(it.id) }

    private fun screen(point: Vec2): Offset? =
        camera.project(lifted(solved().frame, point), SIDE, SIDE)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }

    private fun handle() = chosenHandle(session.view.sketch, definition(), solved(), ::screen)

    private fun pointer() = SketchPointer(session, feature, camera, size, reach = REACH)

    private fun places() = solved().geometry.points.filterKeys { it != SketchPointId.ORIGIN }

    private fun assertNear(expected: Offset, actual: Offset, what: String) =
        assertTrue((expected - actual).getDistance() < NEAR, "$what: $expected, not $actual")

    @Test
    fun aPickedEdgeHasABarOnItsMiddleAlongIt() {
        opened()
        session.view.sketch.pick(lines()[0], adding = false)
        val edge = assertIs<SketchHandle.Edge>(handle())
        val (start, end) = screen(Vec2(0.0, 0.0))!! to screen(Vec2(LINE, 0.0))!!
        assertNear((start + end) / 2f, edge.at, "on the edge's middle")
        assertEquals(0f, edge.along.y, NEAR, "along the edge")
        assertEquals((end - start).getDistance(), edge.length, NEAR, "the edge's length on the screen")
    }

    @Test
    fun severalPickedThingsHaveFourArrowsAtTheMiddleOfTheirBounds() {
        opened()
        lines().forEach { session.view.sketch.pick(it, adding = true) }
        val whole = assertIs<SketchHandle.Whole>(handle())
        val (low, high) = screen(Vec2(0.0, 0.0))!! to screen(Vec2(UPRIGHT_X, UPRIGHT))!!
        assertNear((low + high) / 2f, whole.at, "the middle of all that is picked")
    }

    @Test
    fun noHandleForAPointAloneWhileAToolDrawsOrWhereNothingPickedCanMove() {
        opened()
        session.view.sketch.pick(SketchItem.Point(definition().points.first().id), adding = false)
        assertNull(handle(), "a point alone shows the ways it can move instead")
        session.view.sketch.pick(lines()[0], adding = false)
        session.view.sketch.use(SketchTool.LINE)
        assertNull(handle(), "none while a tool draws")
        opened { ids -> listOf(SketchConstraint.Fixed(ids[0]), SketchConstraint.Fixed(ids[1])) }
        session.view.sketch.pick(lines()[0], adding = false)
        assertNull(handle(), "none where nothing picked can move")
    }

    @Test
    fun draggingTheHandleMovesEveryPickedPointTogetherAsOneEdit() {
        opened()
        lines().forEach { session.view.sketch.pick(it, adding = true) }
        val before = places()
        val moves = ChosenHandleMoves(session) { pointer() }
        val from = handle()!!.at
        val to = screen(Vec2(UPRIGHT_X / 2 + BY.x, UPRIGHT / 2 + BY.y))!!
        moves.onDrag(from, (from + to) / 2f)
        moves.onDrag(from, to)
        moves.onDrop()
        val after = places()
        before.forEach { (id, at) -> assertTrue(after.getValue(id).distanceTo(at + BY) < MM, "$id moved by $BY: ${after[id]}") }
        session.undo()
        assertEquals(before, places(), "the whole drag is one step to undo")
    }

    @Test
    fun aFixedPointStaysWhereItIsAndTheRestMove() {
        opened { ids -> listOf(SketchConstraint.Fixed(ids[2])) }
        lines().forEach { session.view.sketch.pick(it, adding = true) }
        val before = places()
        val fixed = definition().points[2].id
        val moves = ChosenHandleMoves(session) { pointer() }
        val from = handle()!!.at
        moves.onDrag(from, from + Offset(PULL, 0f))
        moves.onDrop()
        assertEquals(before.getValue(fixed), places().getValue(fixed), "the fixed point holds")
        val free = definition().points[0].id
        assertTrue(abs(places().getValue(free).x - before.getValue(free).x) > MM, "the free ones move")
    }

    @Test
    fun escapeTakesTheDragBackWithNothingLeftToUndo() {
        opened()
        lines().forEach { session.view.sketch.pick(it, adding = true) }
        val before = places()
        val moves = ChosenHandleMoves(session) { pointer() }
        val from = handle()!!.at
        moves.onDrag(from, from + Offset(PULL, PULL))
        moves.onBack()
        assertEquals(before, places(), "all is back where it was")
        assertNull(session.view.sketch.dragged)
        assertTrue(session.view.sketch.picked.size == 2, "still picked")
    }

    @Test
    fun aPressWithoutADragClicksWhatLiesUnderIt() {
        opened()
        lines().forEach { session.view.sketch.pick(it, adding = true) }
        ChosenHandleMoves(session) { pointer() }.onPress(screen(Vec2(LINE / 2, 0.0))!!, PointerKeyboardModifiers())
        assertEquals(listOf(lines()[0]), session.view.sketch.picked, "a click on the level line picks it alone")
    }

    private companion object {
        const val SIDE = 600
        const val VIEW_DISTANCE = 200.0
        const val LINE = 40.0
        const val UPRIGHT_X = 60.0
        const val UPRIGHT = 30.0
        const val REACH = 8f
        const val NEAR = 0.5f
        const val MM = 1e-6
        const val PULL = 40f
        val BY = Vec2(10.0, 5.0)
    }
}
