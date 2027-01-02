package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchFeature
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The inspector follows what is picked in an open sketch: a line, a point or a region picked shows
 * its own values and sizes, and only the constraints that involve it, never the sketch's name, Suppress and Delete;
 * those, with every constraint, show only for the sketch itself.
 */
@OptIn(ExperimentalTestApi::class)
class SketchPicksInspectorTest {
    private val part = Session(Part(), "plate")
    private val workspace = Workspace(part)
    private val sketch = FeatureId("F1")
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600

    private fun pointer() = SketchPointer(part, sketch, camera, size, reach = 8f)

    private fun pixel(x: Double, y: Double): Offset = camera.project(Vec3(x, y, 0.0), size.first, size.second)!!.pixel.let {
        Offset(it.x.toFloat(), it.y.toFloat())
    }

    /** A 30 by 20 rectangle, the sketch open. */
    private fun rectangle() {
        part.newSketch()
        workspace.runKeys("R")
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().click(pixel(30.0, 20.0), adding = false)
    }

    private fun drawn() = (part.part.features.single { it.id == sketch }.definition as SketchFeature).sketch

    @Test
    fun aPickedLineShowsItsOwnValuesAndOnlyItsConstraints() = uiTest {
        rectangle()
        val line = drawn().curves.filterIsInstance<SketchCurve.Line>().first()
        part.view.sketch.picked = listOf(SketchItem.Curve(line.id))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onNode(hasTestTag(PICKED_ITEM), useUnmergedTree = true).assertExists()
        onNode(hasTestTag("$NUMBER_FIELD:Length") and hasAnyAncestor(hasTestTag(PICKED_ITEM)), useUnmergedTree = true).assertExists()
        onNode(hasText("Angle") and hasAnyAncestor(hasTestTag(PICKED_ITEM)), useUnmergedTree = true).assertExists()
        listOf("Start", "End", "Free to move", "Fully defined").forEach { label ->
            onNode(hasText(label) and hasAnyAncestor(hasTestTag(PICKED_ITEM)), useUnmergedTree = true).assertDoesNotExist()
        }
        onNode(hasContentDescription(SUPPRESS)).assertDoesNotExist()
        onNode(hasText("Plane")).assertDoesNotExist()
        val involved = constraintsInvolving(drawn(), part.view.sketch.picked)
        assertTrue(involved.isNotEmpty() && involved.size < drawn().constraints.size, "$involved of ${drawn().constraints}")
        assertEquals(involved.size, onAllNodes(hasTestTag(CONSTRAINT_ROW)).fetchSemanticsNodes().size)
        // Its measured length typed becomes a dimension, as typed on the model.
        val field = typedIn(hasTestTag("$NUMBER_FIELD:Length") and hasAnyAncestor(hasTestTag(PICKED_ITEM)))
        field.performTextReplacement("42 mm")
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        val held = drawn().constraints.filterIsInstance<SketchConstraint.Distance>()
            .single { setOf(it.a, it.b) == setOf(line.start, line.end) }
        assertEquals("42 mm", held.value)
        val (a, b) = part.evaluation.sketches.getValue(sketch).geometry.points.let { it.getValue(line.start) to it.getValue(line.end) }
        assertEquals(42.0, a.distanceTo(b), 1e-6)
    }

    @Test
    fun eachPickedLineHasOneLengthAndLightsItsOwnLineOnHover() = uiTest {
        rectangle()
        val chosen = drawn().curves.map { SketchItem.Curve(it.id) }
        part.view.sketch.picked = chosen
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val rows = onAllNodes(hasTestTag(PICKED_ITEM), useUnmergedTree = true)
        assertEquals(4, rows.fetchSemanticsNodes().size)
        val field = hasTestTag("$NUMBER_FIELD:Length") and hasAnyAncestor(hasTestTag(PICKED_ITEM))
        assertEquals(4, onAllNodes(field, useUnmergedTree = true).fetchSemanticsNodes().size)
        rows[1].performMouseInput { moveTo(center) }
        waitForIdle()
        assertEquals<SketchItem?>(chosen[1], part.view.sketch.hovered)
    }

    @Test
    fun theHierarchyAndSelectionNameTheActualCurves() {
        rectangle()
        part.editSketch(sketch) { it.withCircle(Placed.Free(Vec2(10.0, 10.0)), Vec2(15.0, 10.0)) }
        val definition = drawn()
        val circle = SketchItem.Curve(definition.curves.filterIsInstance<SketchCurve.Circle>().single().id)
        val picked = definition.curves.take(2).map { SketchItem.Curve(it.id) } + circle
        assertEquals("2 lines, 1 circle", picksTitle(definition, part.evaluation.sketches[sketch], picked))
        val row = checkNotNull(part.lineLook(sketch, circle))
        assertEquals("Circle", row.text)
        assertEquals(Units.shown.length(5.0), row.detail)
    }

    @Test
    fun pickingALineReadsNoUnrelatedConstraintsAfterIndexing() {
        rectangle()
        val line = drawn().curves.filterIsInstance<SketchCurve.Line>().first()
        listOf(10, 1000).forEach { others ->
            val constraints = object : AbstractList<SketchConstraint>() {
                override val size = others + 1
                var reads = 0

                override fun get(index: Int): SketchConstraint {
                    reads++
                    return if (index == 0) {
                        SketchConstraint.Distance(line.start, line.end, "5 mm")
                    } else {
                        SketchConstraint.Radius(SketchCurveId("R$index"), "1 mm")
                    }
                }
            }
            val definition = drawn().copy(constraints = constraints)
            val bindings = SketchBindings(constraints)
            constraints.reads = 0
            assertEquals(0, bindings.sizing(line))
            assertEquals(listOf(0), bindings.involving(definition, listOf(SketchItem.Curve(line.id))))
            assertEquals(0, constraints.reads)
        }
    }

    @Test
    fun theSketchItselfShowsItsOwnControlsOnlyWithNothingPicked() = uiTest {
        rectangle()
        part.view.sketch.picked = emptyList()
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onNode(namedAction(SUPPRESS) and inInspector()).assertExists()
        onNode(hasTestTag(PICKED_ITEM), useUnmergedTree = true).assertDoesNotExist()
        assertEquals(drawn().constraints.size, onAllNodes(hasTestTag(CONSTRAINT_ROW)).fetchSemanticsNodes().size)
    }

    @Test
    fun constraintsCanBePickedInTheInspectorWithoutAddingRowsToTheRectangle() = uiTest {
        rectangle()
        val mode = part.view.sketch
        mode.picked = emptyList()
        fun rows() = part.view.folds.let { folds ->
            part.listRows(folds.opened, folds.folded, folds.openedIn).filterIsInstance<ListRow.OfLine>().map { it.item }
        }
        val rectangle = drawn().curves.map { SketchItem.Curve(it.id) }
        assertEquals(4, rectangle.size)
        assertEquals(rectangle, rows())
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onAllNodes(hasTestTag(CONSTRAINT_ROW))[0].performClick()
        waitForIdle()
        assertEquals(listOf<SketchItem>(SketchItem.Constraint(0)), mode.picked)
        part.editSketch(sketch) { it.copy(constraints = emptyList()) }
        assertEquals(rectangle, rows())
    }

    @Test
    fun aPickedRegionShowsOnlyTheRegion() = uiTest {
        rectangle()
        val region = regionsOf(part.evaluation.sketches.getValue(sketch)).single()
        part.view.sketch.picked = listOf(SketchItem.Region(region.name))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onNode(hasTestTag(REGIONS_SECTION), useUnmergedTree = true).assertExists()
        onNode(hasContentDescription(SUPPRESS)).assertDoesNotExist()
        onNode(hasText("Plane")).assertDoesNotExist()
        onNode(hasTestTag(CONSTRAINT_ROW)).assertDoesNotExist()
    }

    @Test
    fun picksAreTitledByWhatTheyAre() {
        rectangle()
        val definition = drawn()
        val solved = part.evaluation.sketches.getValue(sketch)
        val line = definition.curves.first()
        assertEquals("Line", picksTitle(definition, solved, listOf(SketchItem.Curve(line.id))))
        val point = definition.points.first()
        assertEquals(
            "1 point, 2 lines",
            picksTitle(definition, solved, definition.curves.take(2).map { SketchItem.Curve(it.id) } + SketchItem.Point(point.id)),
        )
    }

    @Test
    fun constructionSwitchFlipsThePickedCurvesAndBack() {
        rectangle()
        val ids = drawn().curves.take(2).map { it.id }.toSet()
        val made = drawn().asConstruction(ids)
        assertTrue(made.curves.filter { it.id in ids }.all { it.construction })
        assertTrue(made.curves.filterNot { it.id in ids }.none { it.construction })
        assertTrue(made.asConstruction(ids).curves.none { it.construction })
    }
}
