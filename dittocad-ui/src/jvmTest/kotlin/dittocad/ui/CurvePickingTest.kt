package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PathReference
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.model.document.SweepFeature
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Curves picked in the view for a field that wants them, any sketch's, open or not (the coordinator's ask after Sweep):
 * a click picks one, Shift adds, a double click takes every curve joined to it, a click on nothing is done.
 */
@OptIn(ExperimentalTestApi::class)
class CurvePickingTest {
    private fun lines(vararg ends: Pair<Pair<Double, Double>, Pair<Double, Double>>): SketchDefinition {
        val points = ends.flatMap { listOf(it.first, it.second) }.distinct()
        val id = { at: Pair<Double, Double> -> SketchPointId("P${points.indexOf(at) + 1}") }
        return SketchDefinition(
            points = points.map { SketchPoint(id(it), it.first, it.second) },
            curves = ends.mapIndexed { i, (a, b) -> SketchCurve.Line(SketchCurveId("C${points.size + i + 1}"), id(a), id(b)) },
            nextId = points.size + ends.size + 1,
        )
    }

    private val square = lines(
        (-2.0 to -2.0) to (2.0 to -2.0),
        (2.0 to -2.0) to (2.0 to 2.0),
        (2.0 to 2.0) to (-2.0 to 2.0),
        (-2.0 to 2.0) to (-2.0 to -2.0),
    ).copy(plane = SketchPlane.XZ)

    private val built = Part().adding("profile", SketchFeature(square))
    private val profile = built.second
    private val withBent = built.first.adding(
        "bent",
        SketchFeature(
            lines(
                (0.0 to 0.0) to (0.0 to 30.0),
                (0.0 to 30.0) to (20.0 to 30.0),
            ),
        ),
    )
    private val bent = withBent.second
    private val withApart = withBent.first.adding("apart", SketchFeature(lines((40.0 to 0.0) to (40.0 to 30.0))))
    private val apart = withApart.second
    private val part = withApart.first

    private val session = Session(part, "paths").also {
        it.sweepSketch(profile, Sweep.SWEEP)
    }
    private val sweep = session.part.features.last().id

    private fun path() = (session.part.feature(sweep).definition as SweepFeature).path as PathReference.Curves

    private fun ComposeUiTest.pixel(x: Double, y: Double): Offset {
        val size = onNodeWithContentDescription("model view").fetchSemanticsNode().size
        val at = assertNotNull(session.view.camera.project(Vec3(x, y, 0.0), size.width, size.height)).pixel
        return Offset(at.x.toFloat(), at.y.toFloat())
    }

    private fun ComposeUiTest.click(at: Offset, double: Boolean = false) {
        val view = onNodeWithContentDescription("model view")
        view.performMouseInput { moveTo(at) }
        waitForIdle()
        view.performMouseInput { if (double) doubleClick(at) else click(at) }
        waitForIdle()
    }

    @Test
    fun aPatternTakesIndividualSidesOfAClosedSketchAndKeepsItsPlacementOptions() {
        val (solid, source) = part.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("1 mm", "1 mm"), "1 mm"))
        val placement = Placement.Path(PathReference.Edges(emptyList()), reversed = true, follows = true)
        val (made, pattern) = solid.adding("pattern", PatternFeature(source, placement, "4"))
        val picking = Session(made, "pattern")
        picking.pickOnModel(pattern, OnModel.PATH)
        val sides = square.curves.map { it.id }
        sides.forEachIndexed { index, side ->
            picking.pickCurve(SketchCurveKey(profile, side), adding = index > 0, joined = false)
            val selected = PathReference.Curves(profile, sides.take(index + 1))
            assertEquals(placement.copy(path = selected), (picking.part.feature(pattern).definition as PatternFeature).placement)
            assertEquals(emptyList(), picking.evaluation.problems)
        }
    }

    @Test
    fun anySketchsCurvesArePickedInTheViewForTheSweepsPath() = uiTest {
        session.view.select(Selection.Feature(sweep))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        // The path's one select field lists the pick on the model last.
        onNodeWithTag("$SELECT_FIELD:Path").performClick()
        waitForIdle()
        onNodeWithTag("$SELECT_OPTION:${OnModel.PATH.pick}").performClick()
        waitForIdle()
        assertNotNull(session.view.pickingCurves)
        click(pixel(40.0, 15.0))
        assertEquals(PathReference.Curves(apart, listOf(SketchCurveId("C3"))), path(), "a click picks a closed sketch's curve")
        click(pixel(0.0, 15.0), double = true)
        assertEquals(bent, path().sketch)
        assertEquals(2, path().curves.size, "a double click takes the curves joined to it")
        click(pixel(10.0, 30.0))
        assertEquals(1, path().curves.size, "a click alone picks that curve alone")
        onNodeWithContentDescription("model view").performKeyInput { keyDown(Key.ShiftLeft) }
        click(pixel(0.0, 15.0))
        assertEquals(2, path().curves.size, "Shift adds")
        onNodeWithContentDescription("model view").performKeyInput { keyUp(Key.ShiftLeft) }
        click(pixel(80.0, -60.0))
        assertNull(session.view.pickingCurves, "a click on nothing is done")
        assertEquals(
            profile,
            (session.part.feature(sweep).definition as SweepFeature).profile.let {
                (it as ProfileDefinition.Sketched).sketch
            },
        )
    }
}
