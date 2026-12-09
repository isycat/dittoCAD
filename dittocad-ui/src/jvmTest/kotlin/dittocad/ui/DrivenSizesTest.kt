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
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Annotation
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The sizes a feature's definition drives, drawn where they are on the model and edited there. */
@OptIn(ExperimentalTestApi::class)
class DrivenSizesTest {
    private val sample = Session(SampleModel.document().unlocking("thickness", "hole"), SampleModel.TITLE)
    private val values = sample.evaluation.parameters.inScope

    // The default view: from the front right, above.
    private val camera = sample.view.camera

    @Test
    fun aBoxsSizesAreOnItsOutlineAsSeenSetOffOutwards() {
        val sizes = drivenSizes(sample.part.feature(FeatureId("F1")), values, camera).associateBy { it.label }
        val width = sizes.getValue(SizeField.WIDTH.label).annotation as Annotation.Span
        assertEquals(70.0, width.from.distanceTo(width.to), 1e-9)
        // Seen from above at the front right, the plate's width is on its top's far edge, set off away from the part.
        assertEquals(Vec3(0.0, 40.0, 20.0), width.from)
        assertEquals(Vec3.Y, width.away)
        val height = sizes.getValue(SizeField.HEIGHT.label).annotation as Annotation.Span
        assertEquals(Vec3(0.0, 0.0, 20.0), height.from, "on the top's left edge")
        assertEquals(-Vec3.X, height.away)
        val distance = sizes.getValue(SizeField.DISTANCE.label)
        assertEquals("thickness", distance.expression)
        assertEquals("thickness = 20", distance.annotation.text, "a size an expression drives says which")
        val upright = distance.annotation as Annotation.Span
        assertEquals(20.0, upright.from.distanceTo(upright.to), 1e-9)
        assertTrue((upright.away!! dot camera.facing) < 0, "set off along a face turned away: off the part")
    }

    @Test
    fun aPickedFaceShowsOnlyItsOwnSizes() {
        val top = { point: Vec3 -> abs(point.z - 20.0) < 1e-9 }
        val sizes = drivenSizes(sample.part.feature(FeatureId("F1")), values, camera, top).map { it.label }
        assertEquals(listOf(SizeField.WIDTH.label, SizeField.HEIGHT.label), sizes, "the top's width and height, not its thickness")
    }

    @Test
    fun aPickedFacesSizesAreSetOffInItsOwnPlaneAwayFromIt() {
        // The plate's front, y = 0, picked: its sizes lie in its plane, set off away from it, never over it.
        val front = { point: Vec3 -> abs(point.y) < 1e-9 && point.x in -1e-9..70.0 + 1e-9 && point.z in -1e-9..20.0 + 1e-9 }
        val sizes = drivenSizes(sample.part.feature(FeatureId("F1")), values, camera, front).associateBy { it.label }
        sizes.values.map { it.annotation as Annotation.Span }.forEach { span ->
            val away = checkNotNull(span.away)
            assertEquals(0.0, away dot Vec3.Y, 1e-9, "in the front's plane: $away")
            val middle = (span.from + span.to) * 0.5
            assertTrue(!front(middle + away * 1.0), "set off off the face: $away")
        }
    }

    @Test
    fun aSizeGoesWhereItsLineIsOverEmptySpaceRatherThanOverThePickedFace() {
        val top = { point: Vec3 -> abs(point.z - 20.0) < 1e-9 }
        // Over the picked face everywhere but beyond the top's left edge, x < 0.
        val over = { point: Vec3 -> if (point.x < 0.0) Over.AIR else Over.PICKED }
        val sizes = drivenSizes(sample.part.feature(FeatureId("F1")), values, camera, top, over = over).associateBy { it.label }
        val height = sizes.getValue(SizeField.HEIGHT.label).annotation as Annotation.Span
        assertEquals(0.0, height.from.x, 1e-9, "on the left edge, its line over empty space")
        assertEquals(-Vec3.X, height.away)
    }

    @Test
    fun aFlatFacesMainSizesAreMeasuredOnItsOwnEdges() {
        val top = sample.scene.faces.first { it.body == "F1" && it.face.name.value.startsWith("F1.top") }
        val sizes = checkNotNull(mainSizes(top, { Over.AIR }, camera.up, dittocad.numbers.Notation.ON_MODEL))
        // Its long edges are 70, its uncut short edge 40; the notch's arc and the cut edge's pieces count for less.
        assertEquals(listOf("70", "40"), sizes.map { it.text })
        sizes.map { it as Annotation.Span }.forEach { span ->
            assertTrue(
                top.face.edges.any { edge ->
                    setOf(edge.startVertex.position, edge.endVertex.position) == setOf(span.from, span.to)
                },
                "on an edge of its own",
            )
        }
    }

    @Test
    fun aLongNarrowFaceShowsBothItsWaysAcross() {
        // The plate's front is 70 long and 20 high: its height is one of its two sizes, however much shorter (report 78).
        val front = sample.scene.faces.first { key ->
            val plane = key.face.surface as? dittocad.kernel.geometry.Plane
            key.body == "F1" && plane != null && abs(plane.signedDistance(Vec3(20.0, 0.0, 10.0))) < 1e-9 &&
                key.face.normalAt(Vec3(20.0, 0.0, 10.0)).distanceTo(-Vec3.Y) < 1e-9
        }
        val sizes = checkNotNull(mainSizes(front, { Over.AIR }, camera.up, dittocad.numbers.Notation.ON_MODEL))
        assertEquals(listOf("70", "20"), sizes.map { it.text })
        val fields = sample.faceSizeFields(front)
        assertEquals(listOf("70 mm", "20 mm"), fields.map { it.first.text })
        assertTrue(fields.all { it.second != null }, "each edits the number of the plate that drives it")
    }

    @Test
    fun aPickedFaceShowsItsOverallSizesUnlessTheViewShowsEveryEdge() {
        // The plate's top, notched by the hole: its two overall sizes by default, every edge's size when chosen (report 64).
        val top = sample.scene.faces.first { it.body == "F1" && it.face.name.value.startsWith("F1.top") }
        sample.view.select(top)
        assertEquals(listOf("70", "40"), annotationsOf(sample).map { it.text })
        sample.view.faceSizes = FaceSizes.EVERY_EDGE
        val every = annotationsOf(sample).map { it.text }
        assertTrue(every.size > 2 && "R 8" in every, "every edge's size, the notch's too: $every")
    }

    @Test
    fun aFaceThatIsMostlyRoundShowsItsRadius() {
        // The cut's bottom: a disc, whose one main size is across its circle.
        val hole = sample.scene.faces.firstOrNull {
            it.face.surface is dittocad.kernel.geometry.Plane &&
                it.face.edges.all { e -> e.curve is dittocad.kernel.geometry.Circle }
        }
        if (hole != null) {
            val sizes = checkNotNull(mainSizes(hole, { Over.AIR }, camera.up, dittocad.numbers.Notation.ON_MODEL))
            assertEquals(1, sizes.size, "${sizes.map { it.text }}")
        }
    }

    @Test
    fun facesMeasureTheirAreaAndTheOutlineRoundThem() {
        // The plate's end at x = 0 is 40 by 20, uncut; its top meets it along a 40 edge.
        val plate = sample.scene.faces.filter { it.body == "F1" && it.face.surface is dittocad.kernel.geometry.Plane }
        val side = plate.first {
            (it.face.surface as dittocad.kernel.geometry.Plane).frame.z.let { n -> abs(abs(n.x) - 1) < 1e-9 } &&
                faceX(it) < 1e-9
        }
        assertEquals(120.0, outlineOf(listOf(side)), 1e-9, "a rectangle's perimeter")
        val top = plate.first { it.face.name.value.startsWith("F1.top") }
        // Two faces meeting at an edge: the edge they share is not on the outline round them.
        val shared = top.face.edges.intersect(side.face.edges.toSet()).sumOf(::lengthOf)
        assertEquals(outlineOf(listOf(top)) + outlineOf(listOf(side)) - 2 * shared, outlineOf(listOf(top, side)), 1e-9)
        assertEquals(areaOf(listOf(top)) + areaOf(listOf(side)), areaOf(listOf(top, side)), 1e-9)
    }

    @Test
    fun facesThatShareAnEdgeShowItsSizeOnceOnThatEdge() {
        val plate = sample.scene.faces.filter { it.body == "F1" && it.face.surface is dittocad.kernel.geometry.Plane }
        val end = plate.first {
            (it.face.surface as dittocad.kernel.geometry.Plane).frame.z.let { n -> abs(abs(n.x) - 1) < 1e-9 } &&
                faceX(it) < 1e-9
        }
        val top = plate.first { it.face.name.value.startsWith("F1.top") }
        val shared = top.face.edges.filter { it in end.face.edges }
        assertEquals(1, shared.size, "the top and the end meet along one edge")
        val sizes = mainSizesOf(listOf(top, end), { Over.AIR }, camera.up, dittocad.numbers.Notation.ON_MODEL)
        assertEquals(listOf("20", "40", "70"), sizes.map { it.text }.sorted(), "the 40 they share, once")
        val forty = sizes.first { it.text == "40" } as Annotation.Span
        assertEquals(
            setOf(shared.single().startVertex.position, shared.single().endVertex.position),
            setOf(forty.from, forty.to),
            "on the shared edge",
        )
    }

    private fun faceX(key: dittocad.viewport.FaceKey) = key.face.edges.maxOf { it.startVertex.position.x }

    @Test
    fun aCirclesRadiusIsFromItsCentreToItsEdgeAsSeen() {
        val sizes = drivenSizes(sample.part.feature(FeatureId("F3")), values, camera).associateBy { it.label }
        val radius = sizes.getValue(SizeField.RADIUS.label).annotation as Annotation.Radius
        assertEquals(Vec3(70.0, 20.0, 30.0), radius.centre, "on the cap the viewer sees")
        assertEquals(8.0, radius.centre.distanceTo(radius.to), 1e-9)
        assertEquals(0.0, (radius.to - radius.centre) dot camera.facing, 1e-9, "across the view")
        assertEquals("hole = 8", radius.text)
    }

    /** The number field opened on the model for [label], not the inspector's for the same number. */
    private fun ComposeUiTest.onModel(label: String) =
        onNode(hasTestTag("$NUMBER_FIELD:$label") and hasAnyAncestor(hasTestTag(SIZE_EDITOR)))

    @Test
    fun aSizeEditedOnTheModelIsOneUndo() = uiTest {
        val workspace = Workspace(sample)
        setContent { DittoScreen(workspace) }
        sample.view.select(Selection.Feature(FeatureId("F1")))
        val before = sample.part
        onNodeWithTag("$DRIVEN_SIZE:Distance").performClick()
        onModel("Distance").performTextReplacement("25")
        onModel("Distance").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        onNodeWithTag(SIZE_EDITOR).assertDoesNotExist()
        sample.undo()
        assertEquals(before, sample.part, "one undo puts it back")
        assertTrue(!sample.canUndo, "and nothing else was recorded")
    }

    @Test
    fun aSizeIsEditedOnTheModelAndKeepsItsExpressionAsTyped() = uiTest {
        val workspace = Workspace(sample)
        setContent { DittoScreen(workspace) }
        sample.view.select(Selection.Feature(FeatureId("F1")))
        onNodeWithTag("$DRIVEN_SIZE:Distance").performClick()
        onModel("Distance").performTextReplacement("30 deg")
        onModel("Distance").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        onNodeWithTag(SIZE_EDITOR).assertExists()
        onModel("Distance").performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithTag(SIZE_EDITOR).assertDoesNotExist()
        assertEquals(
            "thickness",
            (sample.part.feature(FeatureId("F1")).definition as ExtrudeFeature).distance,
            "an angle is not a length",
        )
        onNodeWithTag("$DRIVEN_SIZE:Distance").performClick()
        onModel("Distance").performTextReplacement("25")
        onModel("Distance").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(
            "25 mm",
            (sample.part.feature(FeatureId("F1")).definition as ExtrudeFeature).distance,
            "a bare number is a length in millimetres, kept with its unit written out, the distance's own",
        )
        assertEquals("20 mm", sample.part.parameters.single { it.name == "thickness" }.expression, "the parameter left as it was")
        onNodeWithTag("$DRIVEN_SIZE:Width").performClick()
        onModel("Width").performTextReplacement("thickness * 4")
        onModel("Width").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        val profile = (sample.part.feature(FeatureId("F1")).definition as ExtrudeFeature).profile
        assertEquals(ProfileDefinition.Rectangle("thickness * 4", "40 mm"), profile)
        onNodeWithTag(SIZE_EDITOR).assertDoesNotExist()
        onNodeWithTag("$DRIVEN_SIZE:Distance").performClick()
        onModel("Distance").performTextReplacement("thickness + 5")
        onModel("Distance").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(
            "thickness + 5 mm",
            (sample.part.feature(FeatureId("F1")).definition as ExtrudeFeature).distance,
            "a bare number added to a length is a length in millimetres too",
        )
    }
}
