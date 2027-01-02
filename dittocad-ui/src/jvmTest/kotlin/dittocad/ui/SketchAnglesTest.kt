package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import dittocad.code.units.Dimension
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.angleArms
import dittocad.viewport.Annotation
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Angles between a sketch's lines: dimensioned from two picked lines, drawn as an arc between them, edited there. */
@OptIn(ExperimentalTestApi::class)
class SketchAnglesTest {
    private val part = Session(Part(), "bracket")
    private val workspace = Workspace(part)
    private val sketch = FeatureId("F1")
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600

    private fun pointer() = SketchPointer(part, sketch, camera, size, reach = 8f)

    private fun pixel(x: Double, y: Double): Offset = camera.project(Vec3(x, y, 0.0), size.first, size.second)!!.pixel.let {
        Offset(it.x.toFloat(), it.y.toFloat())
    }

    private fun definition() = (part.part.feature(sketch).definition as SketchFeature).sketch

    private fun shown() = sketchSizesShown(definition(), part.evaluation.sketches.getValue(sketch), emptyMap())

    /** A level line 40 long from the origin and another from the origin to (30, 30), both picked. */
    private fun twoLinesPicked() {
        part.newSketch()
        workspace.runKeys("L")
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().click(pixel(40.0, 0.0), adding = false)
        workspace.runKeys("Escape")
        // The line tool is still taken: a chain ended, the next line starts at the next click.
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().click(pixel(30.0, 30.0), adding = false)
        workspace.runKeys("Escape")
        workspace.runKeys("Escape")
        pointer().click(pixel(20.0, 0.0), adding = false)
        pointer().click(pixel(15.0, 15.0), adding = true)
        assertEquals(2, part.view.sketch.picked.size)
    }

    /** The angle between the sketch's two lines' arms as solved now. */
    private fun solvedAngle(): Double {
        val points = part.evaluation.sketches.getValue(sketch).geometry.points
        val (a, b) = definition().curves.filterIsInstance<SketchCurve.Line>()
        return assertNotNull(
            angleArms(points.getValue(a.start), points.getValue(a.end), points.getValue(b.start), points.getValue(b.end)),
        ).between
    }

    @Test
    fun twoPickedLinesAreDimensionedByTheAngleBetweenThemAsItIsNow() {
        twoLinesPicked()
        assertTrue(workspace.runCommand(SketchCommands.constraintCommand(ConstraintKind.DIMENSION)))
        val angle = definition().constraints.filterIsInstance<SketchConstraint.Angle>().single()
        assertEquals("45 deg", angle.value)
        val drawn = shown().map { it.shown }.single { it.annotation is Annotation.Angle }
        assertEquals(Dimension.ANGLE, drawn.dimension)
        val arc = assertIs<Annotation.Angle>(drawn.annotation)
        assertEquals("45°", arc.text)
        assertEquals(0.0, arc.vertex.distanceTo(Vec3.ZERO), 1e-9, "where the lines meet")
        assertEquals(PI / 4, solvedAngle(), 1e-9)
        val names = SketchNames(definition(), part.evaluation.sketches.getValue(sketch))
        assertTrue(names.constraint(angle).startsWith("Angle 45 deg from line"), names.constraint(angle))
    }

    @Test
    fun theAngleIsEditedOnTheSketchAndTheLinesTurnToIt() = uiTest {
        twoLinesPicked()
        assertTrue(workspace.runCommand(SketchCommands.constraintCommand(ConstraintKind.DIMENSION)))
        val angle = shown().map { it.shown }.single { it.annotation is Annotation.Angle }
        val label = angle.label
        setContent { DittoScreen(workspace) }
        assertEquals("Angle", label, "named by what it holds")
        onNodeWithTag(SIZE_EDITOR).assertExists()
        onModel(label).performTextReplacement("30 deg")
        onModel(label).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("30 deg", definition().constraints.filterIsInstance<SketchConstraint.Angle>().single().value)
        assertEquals(PI / 6, solvedAngle(), 1e-9)
        assertEquals(emptySet(), part.evaluation.sketches.getValue(sketch).conflicting)
    }

    @Test
    fun theAnglesTextIsDraggedAndItsArcFollowsIt() {
        twoLinesPicked()
        assertTrue(workspace.runCommand(SketchCommands.constraintCommand(ConstraintKind.DIMENSION)))
        val angle = shown().single { it.shown.annotation is Annotation.Angle }
        val place = assertNotNull(angle.place, "an angle's text can be dragged")
        part.editSketch(sketch) { place(it, Vec2(20.0, 5.0)) }
        val moved = assertIs<Annotation.Angle>(shown().single { it.shown.annotation is Annotation.Angle }.shown.annotation)
        assertEquals(0.0, assertNotNull(moved.label).distanceTo(Vec3(20.0, 5.0, 0.0)), 1e-9, "its text where it was put")
        assertEquals(Vec2(20.0, 5.0).length, moved.radius, 1e-9, "its arc through the text")
        assertEquals(PI / 4, solvedAngle(), 1e-9, "the drawing is unchanged")
    }

    @Test
    fun draggingOutsideACornerShowsTheReflexAngleWithoutMovingEitherLine() {
        twoLinesPicked()
        workspace.runCommand(SketchCommands.constraintCommand(ConstraintKind.DIMENSION))
        fun arc() = shown().single { it.shown.annotation is Annotation.Angle }
        val place = assertNotNull(arc().place)
        part.editSketch(sketch) { place(it, Vec2(-5.0, 12.0)) }
        val outside = assertIs<Annotation.Angle>(arc().shown.annotation)
        assertEquals(7 * PI / 4, outside.turn, 1e-9)
        assertEquals("315°", outside.text)
        assertEquals(PI / 4, solvedAngle(), 1e-9)
        part.editSketch(sketch) { place(it, Vec2(12.0, 5.0)) }
        assertEquals("45 deg", arc().shown.expression)
    }

    @Test
    fun aCrossingShowsTheAdjacentSectorAndKeepsTheOriginalSum() {
        part.newSketch()
        part.editSketch(sketch) { empty ->
            val first = empty.withLine(Placed.Free(Vec2(-10.0, 0.0)), Placed.Free(Vec2(40.0, 0.0))).first
            val both = first.withLine(Placed.Free(Vec2(-10.0, -10.0)), Placed.Free(Vec2(30.0, 30.0))).first
            val (a, b) = both.curves
            both.constrained(SketchConstraint.Angle(a.id, b.id, "90° / 2"))
        }
        fun arc() = shown().single { it.shown.annotation is Annotation.Angle }
        val place = assertNotNull(arc().place)
        part.editSketch(sketch) { place(it, Vec2(-5.0, 12.0)) }
        val other = assertIs<Annotation.Angle>(arc().shown.annotation)
        assertEquals(3 * PI / 4, other.turn, 1e-9)
        assertEquals("180° - (90° / 2)", arc().shown.expression)
        part.editSketch(sketch) { place(it, Vec2(12.0, 5.0)) }
        assertEquals("90° / 2", arc().shown.expression)
        assertEquals(PI / 4, solvedAngle(), 1e-9)
    }

    @Test
    fun escapeAfterDimensionTakesBackOnlyTheNewDimension() = uiTest {
        twoLinesPicked()
        val before = definition()
        workspace.runCommand(SketchCommands.constraintCommand(ConstraintKind.DIMENSION))
        setContent { DittoScreen(workspace) }
        onModel("Angle").performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertEquals(before, definition())
    }

    private fun ComposeUiTest.onModel(label: String) =
        typedIn(hasTestTag("$NUMBER_FIELD:$label") and hasAnyAncestor(hasTestTag(SIZE_EDITOR)))
}
