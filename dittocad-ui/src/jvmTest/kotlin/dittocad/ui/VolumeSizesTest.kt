package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.DraftFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveFeature
import dittocad.model.document.RotationAxis
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.viewport.Annotation
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every kind of volume shows the sizes its definition has on the model, where they are edited as any size is. */
@OptIn(ExperimentalTestApi::class)
class VolumeSizesTest {
    private val swept = FeatureId("F2")
    private val session: Session

    init {
        var drawn = SketchDefinition()
        val corners = listOf(0.0 to 0.0, 30.0 to 0.0, 0.0 to 20.0).map { (x, y) ->
            drawn.addingPoint(x, y).also { drawn = it.first }.second
        }
        corners.indices.forEach { i ->
            drawn = drawn.addingCurve { SketchCurve.Line(it, corners[i], corners[(i + 1) % corners.size]) }.first
        }
        val (withSketch, sketch) = Part().adding("triangle", SketchFeature(drawn))
        session = Session(withSketch.adding("wedge", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "12 mm")).first, "wedge")
    }

    private fun sizesOf(feature: FeatureId, of: Session = session) = drivenSizes(
        of.part.feature(feature),
        of.evaluation.parameters.inScope,
        of.view.camera,
        scene = of.view.shown,
        sketches = of::solvedSketch,
        tool = of.evaluation.tools[feature],
    )

    /** A 10 by 30 rectangle turned [angle] about its side on the sketch's y axis. */
    private fun turned(angle: String): Session {
        var drawn = SketchDefinition()
        val corners = listOf(0.0 to 0.0, 10.0 to 0.0, 10.0 to 30.0, 0.0 to 30.0).map { (x, y) ->
            drawn.addingPoint(x, y).also {
                drawn =
                    it.first
            }.second
        }
        corners.indices.forEach { i ->
            drawn = drawn.addingCurve { SketchCurve.Line(it, corners[i], corners[(i + 1) % corners.size]) }.first
        }
        val (withSketch, sketch) = Part().adding("profile", SketchFeature(drawn))
        return Session(
            withSketch.adding("turned", RevolveFeature(ProfileDefinition.Sketched(sketch), angle = angle)).first,
            "turned",
        )
    }

    private fun ComposeUiTest.onModel(label: String) =
        typedIn(hasTestTag("$NUMBER_FIELD:$label") and hasAnyAncestor(hasTestTag(SIZE_EDITOR)))

    @Test
    fun aSketchedExtrusionShowsItsDistanceOnAnEdgeItsSidesSweep() {
        assertEquals(emptyList(), session.evaluation.problems)
        val distance = sizesOf(swept).single { it.label == SizeField.DISTANCE.label }
        val span = distance.annotation as Annotation.Span
        assertEquals(12.0, span.from.distanceTo(span.to), 1e-9, "as long as it runs")
        assertTrue(abs((span.to - span.from).normalized() dot Vec3.Z) > 1 - 1e-9, "along the sweep")
        assertEquals("12", span.text)
        assertEquals("12 mm", distance.expression)
    }

    @Test
    fun aRevolvesAngleIsAnArcAboutItsAxisTheWayItTurnsAWholeTurnAWholeCircle() {
        val quarter = turned("90 deg")
        assertEquals(emptyList(), quarter.evaluation.problems)
        val angle = sizesOf(swept, quarter).single().annotation as Annotation.Angle
        assertEquals(PI / 2, angle.turn, 1e-9)
        assertEquals(10.0, angle.radius, 1e-9, "through its rim, farthest from the axis")
        assertEquals(0.0, angle.vertex.x, 1e-9, "on the axis")
        assertEquals(0.0, angle.vertex.z, 1e-9)
        val body = quarter.view.shown.bodies.single().body
        assertTrue(body.bounds.contains(angle.at(0.5), 1e-6), "round the way it turned: ${angle.at(0.5)}")
        assertEquals("90°", angle.text)
        val whole = sizesOf(swept, turned("360 deg")).single().annotation as Annotation.Angle
        assertEquals(2 * PI, whole.turn, 1e-9)
    }

    @Test
    fun aFacePressedOrPulledShowsItsDistanceFromWhereTheFaceWasOverAFaceThatStretched() {
        listOf("6 mm" to 1.0, "-4 mm" to -1.0).forEach { (distance, way) ->
            val (part, pulled) = session.part.adding("pull", FaceMoveFeature(FaceReference("F2.top"), distance))
            val pressed = Session(part, "pulled")
            assertEquals(emptyList(), pressed.evaluation.problems)
            val size = sizesOf(pulled, pressed).single()
            val span = size.annotation as Annotation.Span
            assertEquals(abs(lengthOf(distance)), span.from.distanceTo(span.to), 1e-9, "as far as $distance moved it")
            assertTrue(abs((span.to - span.from).normalized() dot Vec3.Z) > 1 - 1e-9, "along the face's normal, $way")
            // A length reads and is typed as its magnitude; set, it keeps the way the face went.
            assertEquals(distance.removePrefix("-"), size.expression)
            pressed.setDrivenSize(pulled, size, "2 mm")
            val kept = if (way < 0) "-2 mm" else "2 mm"
            assertEquals(kept, (pressed.part.feature(pulled).definition as FaceMoveFeature).distance, "set there, the same way")
        }
    }

    /** Two copies along a slanted line on the model: the way they go is read off the source and its copy, so both show. */
    @Test
    fun aPatternOfTwoAlongASlantedLineShowsItsSpacingAndItsHandle() {
        val slant = kotlin.math.sqrt(0.5)
        val (placed, line) = session.part.adding("line", ConstructionFeature(Datum.Line(Axis.X)))
        val lined = placed.updating(line) { it.copy(rotation = listOf("0 deg", "0 deg", "45 deg")) }
        val (part, pattern) = lined.adding(
            "repeat",
            PatternFeature(swept, Placement.Along(spacing = "40 mm", along = RotationAxis.Construction(line)), "2"),
        )
        val two = Session(part, "two")
        assertEquals(emptyList(), two.evaluation.problems)
        val spacing = sizesOf(pattern, two).single { it.label == SizeField.SPACING.label }.annotation as Annotation.Span
        val step = spacing.to - spacing.from
        assertEquals(40.0, step.length, 1e-6, "as far as the spacing")
        assertEquals(1.0, step.normalized() dot Vec3(slant, slant, 0.0), 1e-6, "along the line")
        two.view.select(Selection.Feature(pattern))
        val handle = checkNotNull(handlesShown(two)).second.single { it.name == HandleName.SPACING }
        assertEquals(1.0, handle.direction dot Vec3(slant, slant, 0.0), 1e-6, "its handle along the line too")
        two.dragTo(pattern, checkNotNull(handle.drag(handle.length + 5.0)))
        assertEquals("45 mm", ((two.part.feature(pattern).definition as PatternFeature).placement as Placement.Along).spacing)
    }

    private fun lengthOf(written: String) = written.removeSuffix(" mm").toDouble()

    private fun repeated(placement: Placement, count: String = "3"): Pair<Session, FeatureId> {
        val (part, pattern) = session.part.adding("repeat", PatternFeature(swept, placement, count))
        return Session(part, "repeated").also { assertEquals(emptyList(), it.evaluation.problems) } to pattern
    }

    @Test
    fun aPatternAlongAnAxisShowsItsSpacingBetweenTheSourceAndItsFirstCopyAndItsCount() {
        val (repeated, pattern) = repeated(Placement.Along(Axis.X, "40 mm"))
        val sizes = sizesOf(pattern, repeated).associateBy { it.label }
        val spacing = sizes.getValue(SizeField.SPACING.label).annotation as Annotation.Span
        assertEquals(Vec3(40.0, 0.0, 0.0), spacing.to - spacing.from, "from the source to the same point of its first copy")
        assertEquals("40", spacing.text)
        assertEquals("3", sizes.getValue(SizeField.COUNT.label).annotation.text)
        repeated.setDrivenSize(pattern, sizes.getValue(SizeField.SPACING.label), "50 mm")
        repeated.setDrivenSize(pattern, sizes.getValue(SizeField.COUNT.label), "4")
        val set = repeated.part.feature(pattern).definition as PatternFeature
        assertEquals(Placement.Along(Axis.X, "50 mm") to "4", set.placement to set.count)
    }

    @Test
    fun aPatternRoundAnAxisShowsItsAngleFromTheSourceAWholeTurnAWholeCircle() {
        val (whole, pattern) = repeated(Placement.Around(Axis.Z, listOf("-10 mm", "0 mm", "0 mm"), "360 deg"), "4")
        val angle = sizesOf(pattern, whole).single { it.label == SizeField.ANGLE.label }.annotation as Annotation.Angle
        assertEquals(2 * PI, angle.turn, 1e-9)
        assertEquals(Vec3(-10.0, 0.0, angle.vertex.z), angle.vertex, "on the axis")
        val (half, again) = repeated(Placement.Around(Axis.Z, listOf("-10 mm", "0 mm", "0 mm"), "180 deg"), "3")
        val arc = sizesOf(again, half).single { it.label == SizeField.ANGLE.label }.annotation as Annotation.Angle
        assertEquals(PI, arc.turn, 1e-9)
        val source = half.view.shown.bodies.first { it.id == swept.value }.body
        assertTrue(source.bounds.contains(arc.vertex + arc.from * arc.radius, 1e-6), "it starts on the source")
    }

    /** A 40 by 30 by 20 block with [made] from its faces. */
    private fun block(made: (FeatureId) -> FeatureDefinition): Pair<Session, FeatureId> {
        val (part, block) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))
        val (withIt, feature) = part.adding("made", made(block))
        return Session(withIt, "block").also { assertEquals(emptyList(), it.evaluation.problems) } to feature
    }

    @Test
    fun aShellShowsItsThicknessAcrossAWallFromTheHollowToTheOutside() {
        val (shelled, shell) = block { ShellFeature("2 mm", open = listOf(FaceReference("${it.value}.top"))) }
        val size = sizesOf(shell, shelled).single()
        val span = size.annotation as Annotation.Span
        assertEquals(2.0, span.from.distanceTo(span.to), 1e-9)
        assertEquals("2", span.text)
        shelled.setDrivenSize(shell, size, "3 mm")
        assertEquals("3 mm", (shelled.part.feature(shell).definition as ShellFeature).thickness)
    }

    @Test
    fun aDraftShowsItsAngleFromTheWayItPullsToAFaceItDrafted() {
        val (drafted, draft) = block { block -> DraftFeature((0..3).map { FaceReference("${block.value}.side$it") }, "5 deg") }
        val size = sizesOf(draft, drafted).single()
        val angle = size.annotation as Annotation.Angle
        assertEquals(5 * PI / 180, angle.turn, 1e-9)
        assertEquals(Vec3.Z, angle.from, "from the way it pulls")
        assertEquals(0.0, angle.vertex.z, 1e-9, "where the face crosses the neutral plane")
        drafted.setDrivenSize(draft, size, "7 deg")
        assertEquals("7 deg", (drafted.part.feature(draft).definition as DraftFeature).angle)
    }

    @Test
    fun aRevolvesAngleIsEditedOnTheModel() = uiTest {
        val quarter = turned("90 deg")
        Workspace(quarter).let { made -> setContent { DittoScreen(made) } }
        quarter.view.select(Selection.Feature(swept))
        onNodeWithTag("$DRIVEN_SIZE:${SizeField.ANGLE.label}").performClick()
        onModel(SizeField.ANGLE.label).performTextReplacement("120")
        onModel(SizeField.ANGLE.label).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("120 deg", (quarter.part.feature(swept).definition as RevolveFeature).angle)
    }

    @Test
    fun aSketchedExtrusionsDistanceIsEditedOnTheModel() = uiTest {
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        session.view.select(Selection.Feature(swept))
        onNodeWithTag("$DRIVEN_SIZE:${SizeField.DISTANCE.label}").performClick()
        onModel(SizeField.DISTANCE.label).performTextReplacement("20")
        onModel(SizeField.DISTANCE.label).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("20 mm", (session.part.feature(swept).definition as ExtrudeFeature).distance)
        assertEquals(emptyList(), session.evaluation.problems)
    }
}
