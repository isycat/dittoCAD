package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.kernel.check.MassProperties
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.viewport.FaceKey
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A picked volume patterned or mirrored from the selection's actions, its placement and plane then set in the inspector. */
@OptIn(ExperimentalTestApi::class)
class RepeatCommandTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")
    private val session = Session(Part().adding("block", block).first, "block")
    private val workspace = Workspace(session)

    private fun volume(body: String) = MassProperties.of(session.evaluation.bodies.getValue(BodyId(body))).volume

    private fun bounds(body: String) = session.evaluation.bodies.getValue(BodyId(body)).bounds

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun aPickedVolumeIsPatternedAlongXApartAndPlacedRoundAnAxisInTheInspector() = runComposeUiTest {
        assertFalse(workspace.available(Commands.PATTERN), "not without a volume picked")
        session.view.select(Selection.Body(BodyId("F1")))
        assertTrue(workspace.runCommand(Commands.PATTERN))
        val pattern = session.part.features.last()
        val along = Placement.Along(Axis.X, "15 mm")
        assertEquals(
            PatternFeature(FeatureId("F1"), along, "3", body = BodyId("F1")),
            pattern.definition,
            "the body picked, whole",
        )
        assertEquals(Selection.Feature(pattern.id), session.view.selection, "selected, for its placement to be set")
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(setOf("F1", "F2/2", "F2/3"), session.evaluation.bodies.keys.map { it.value }.toSet())
        assertNear(1000.0, volume("F2/3"), "each copy the block's volume")
        assertNear(30.0, bounds("F2/3").min.x, "the third 30 mm along X, apart from the second")
        assertEquals("pattern", kindOf(pattern))
        assertEquals("pattern", pattern.name, "named in lowercase, as every feature is")

        setContent { App(workspace) }
        onNodeWithText("Around").performClick()
        waitForIdle()
        assertIs<Placement.Around>((session.part.features.last().definition as PatternFeature).placement)
        assertEquals(emptyList(), session.evaluation.problems)
        assertNear(-5.0 - 5.0 * sqrt(3.0), bounds("F2/2").min.x, "a third of a turn about Z takes the block's far corner to x = -5 - 5√3")
    }

    @Test
    fun aPatternIsPlacedAlongASketchedPathInTheInspector() = runComposeUiTest {
        var path = SketchDefinition()
        val (start, end) = listOf(0.0 to 0.0, 0.0 to 40.0).map { (x, y) -> path.addingPoint(x, y).also { path = it.first }.second }
        val line = path.addingCurve { SketchCurve.Line(it, start, end) }.also { path = it.first }.second
        val sketched = Session(Part().adding("block", block).first.adding("path", SketchFeature(path)).first, "path")
        val inside = Workspace(sketched)
        sketched.view.select(Selection.Body(BodyId("F1")))
        assertTrue(inside.runCommand(Commands.PATTERN))
        setContent { App(inside) }
        onNodeWithText("Path").performClick()
        waitForIdle()
        val placement = (sketched.part.features.last().definition as PatternFeature).placement
        assertEquals(Placement.Path(FeatureId("F2"), listOf(line)), placement, "along the sketch's line")
        assertEquals(emptyList(), sketched.evaluation.problems)
        val last = sketched.evaluation.bodies.getValue(BodyId("F3/3")).bounds
        assertNear(40.0, last.min.y, "the last copy at the line's far end")
    }

    @Test
    fun aPickedBodyIsMirroredWholeWithWhatLaterFeaturesCutFromIt() {
        val plate = ExtrudeFeature(
            ProfileDefinition.Rectangle("30 mm", "20 mm"),
            "5 mm",
            origin = listOf("10 mm", "0 mm", "0 mm"),
        )
        val hole = ExtrudeFeature(
            ProfileDefinition.Circle("3 mm"),
            "5 mm",
            origin = listOf("25 mm", "10 mm", "0 mm"),
            operation = Operation.Cut(),
        )
        val drilled = Session(Part().adding("plate", plate).first.adding("hole", hole).first, "plate")
        drilled.view.select(Selection.Body(BodyId("F1")))
        assertTrue(Workspace(drilled).runCommand(Commands.MIRROR))
        assertEquals(emptyList(), drilled.evaluation.problems)
        val image = MassProperties.of(drilled.evaluation.bodies.getValue(BodyId("F3"))).volume
        assertNear(30.0 * 20.0 * 5.0 - PI * 9.0 * 5.0, image, "the plate's image has its hole")
        assertNear(-40.0, drilled.evaluation.bodies.getValue(BodyId("F3")).bounds.min.x, "reflected in the YZ plane")
    }

    @Test
    fun aPickedHoleIsPatternedAsItCuts() {
        val plate = ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "20 mm"), "5 mm")
        val hole = ExtrudeFeature(
            ProfileDefinition.Circle("2 mm"),
            "5 mm",
            origin = listOf("5 mm", "10 mm", "0 mm"),
            operation = Operation.Cut(),
        )
        val drilled = Session(Part().adding("plate", plate).first.adding("hole", hole).first, "plate")
        drilled.view.select(Selection.Feature(FeatureId("F2")))
        assertTrue(Workspace(drilled).runCommand(Commands.PATTERN))
        val pattern = drilled.part.features.last().definition as PatternFeature
        assertEquals(Operation.Cut(), pattern.operation, "the copies cut, as the hole does")
        assertEquals(emptyList(), drilled.evaluation.problems)
        val left = MassProperties.of(drilled.evaluation.bodies.getValue(BodyId("F1"))).volume
        assertNear(60.0 * 20.0 * 5.0 - 3 * PI * 4.0 * 5.0, left, "the plate less three holes")
    }

    @Test
    fun aPickedVolumeIsMirroredInTheYzPlaneThenInAFacePickedForIt() = runComposeUiTest {
        session.view.select(Selection.Feature(FeatureId("F1")))
        assertTrue(workspace.runCommand(Commands.MIRROR))
        val mirror = session.part.features.last()
        assertEquals(MirrorFeature(FeatureId("F1"), PlaneReference.Principal()), mirror.definition)
        assertEquals(emptyList(), session.evaluation.problems)
        assertNear(1000.0, volume("F2"), "the image keeps the block's volume")
        assertNear(-10.0, bounds("F2").min.x, "reflected in the YZ plane")
        assertEquals("mirror", kindOf(mirror))

        setContent { App(workspace) }
        onNodeWithText("Face").performClick()
        waitForIdle()
        assertEquals(mirror.id, session.view.pickingFace, "it waits for a face")
        val body = session.evaluation.bodies.getValue(BodyId("F1"))
        val side = body.faces.single { face -> abs(face.bounds.min.x - 10.0) < 1e-9 && abs(face.bounds.max.x - 10.0) < 1e-9 }
        session.facePicked(mirror.id, FaceKey("F1", side))
        session.view.pickingFace = null
        waitForIdle()
        assertIs<PlaneReference.Face>((session.part.features.last().definition as MirrorFeature).plane)
        assertEquals(emptyList(), session.evaluation.problems)
        assertNear(10.0, bounds("F2").min.x, "reflected in the block's face at x = 10 mm")
        assertNull(session.view.pickingFace)
    }
}
