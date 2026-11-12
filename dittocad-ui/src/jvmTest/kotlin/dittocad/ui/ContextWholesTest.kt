package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PathReference
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SweepFeature
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * The rest of report 285: a double click in an edit context takes the whole of what is there, a blend's volume or a
 * path's joined curves, one change in all; a pattern's or mirror's source is picked with a click.
 */
@OptIn(ExperimentalTestApi::class)
class ContextWholesTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")

    private fun ComposeUiTest.open(session: Session, feature: FeatureId) {
        session.view.camera = session.view.camera.turnedTo(Vec3(1.0, -1.0, 1.0).normalized())
        session.view.enter(null, feature)
        setContent { App(Workspace(session)) }
        waitForIdle()
    }

    private fun ComposeUiTest.click(session: Session, x: Double, y: Double, z: Double, double: Boolean = false) {
        val view = onNodeWithContentDescription("model view")
        val size = view.fetchSemanticsNode().size
        val at = assertNotNull(session.view.camera.project(Vec3(x, y, z), size.width, size.height)).pixel.let {
            Offset(it.x.toFloat(), it.y.toFloat())
        }
        mainClock.advanceTimeBy(CLICKS_APART)
        view.performMouseInput { moveTo(at) }
        waitForIdle()
        view.performMouseInput { if (double) doubleClick(at) else click(at) }
        waitForIdle()
    }

    @Test
    fun aDoubleClickInABlendsContextTakesTheWholeVolumeInOneChange() = runComposeUiTest {
        val edge = EdgeReference(FaceReference("F1.bottom"), FaceReference("F1.side0"))
        val chamfer = BlendFeature(listOf(edge), "2 mm", BlendShape.CHAMFER)
        val (part, round) = Part().adding("block", block).first.adding("round", chamfer)
        val session = Session(part, "volume")
        val blend = { session.part.feature(round).definition as BlendFeature }
        open(session, round)
        click(session, 20.0, 20.0, 20.0, double = true)
        assertEquals(listOf(BodyId("F1")), blend().bodies, "a double click takes the volume")
        assertEquals(emptyList(), blend().faces, "in place of the face its first click took")
        assertEquals(emptyList(), session.evaluation.problems)
        session.undo()
        assertEquals(chamfer, blend(), "one change in all")
        click(session, 20.0, 20.0, 20.0, double = true)
        click(session, 20.0, 20.0, 20.0, double = true)
        assertEquals(emptyList(), blend().bodies, "a double click on a volume it has takes it away")
    }

    @Test
    fun aDoubleClickInAPathsContextTakesEveryCurveJoinedToTheOneThere() = runComposeUiTest {
        val square = listOf(-2.0 to -2.0, 2.0 to -2.0, 2.0 to 2.0, -2.0 to 2.0)
        val upright = lines(square, closed = true).copy(plane = SketchPlane.XZ)
        val (withProfile, profile) = Part().adding("profile", SketchFeature(upright))
        val (part, bent) = withProfile.adding("bent", SketchFeature(lines(listOf(0.0 to 0.0, 0.0 to 30.0, 20.0 to 30.0))))
        val session = Session(part, "chain").also { it.sweepSketch(profile, Sweep.SWEEP) }
        val sweep = session.part.features.last().id
        val path = { (session.part.feature(sweep).definition as SweepFeature).path }
        open(session, sweep)
        click(session, 10.0, 30.0, 0.0)
        assertEquals(PathReference(bent, listOf(SketchCurveId("C4"))), path())
        click(session, 0.0, 15.0, 0.0, double = true)
        assertEquals(setOf(SketchCurveId("C4"), SketchCurveId("C5")), path().curves.toSet(), "every curve joined to it")
    }

    @Test
    fun aPatternsSourceIsPickedInItsContext() = runComposeUiTest {
        val (blocks, _) = Part().adding("a", block).first.adding("b", block.copy(origin = listOf("60 mm", "0 mm", "0 mm")))
        val (part, pattern) = blocks.adding(
            "pattern",
            PatternFeature(FeatureId("F1"), Placement.Along(Axis.Y, "60 mm"), body = BodyId("F1")),
        )
        val session = Session(part, "source")
        val source = { (session.part.feature(pattern).definition as PatternFeature).let { it.source to it.body } }
        open(session, pattern)
        click(session, 80.0, 20.0, 20.0)
        assertEquals(FeatureId("F2") to BodyId("F2"), source(), "a click on a volume makes it what the pattern repeats")
        assertEquals(emptyList(), session.evaluation.problems)
        click(session, 80.0, 20.0, 20.0)
        assertEquals(FeatureId("F2") to BodyId("F2"), source(), "a pattern always repeats something: a click on its source keeps it")
        session.undo()
        assertEquals(FeatureId("F1") to BodyId("F1"), source(), "one undo step")
    }
}
