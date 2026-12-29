package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import dittocad.kernel.math.Vec3
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.DraftFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Report 345: a feature's own handle stands on what it made, so on what its edit context picks. A double click there
 * opens the context as one on the model does, and a click there in the context adds or takes away what is under it;
 * neither waits to bring the size to the next click, which made the next pick change the size instead. Each feature
 * that acts on edges or faces, with what a click beside its handle adds.
 */
@OptIn(ExperimentalTestApi::class)
class HandleOverPicksTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")
    private val topFront = EdgeReference(FaceReference("F1.side0"), FaceReference("F1.top"))

    /** A kind of feature, made on the block, what it acts on, and its size. */
    private class Kind(
        val name: String,
        val definition: FeatureDefinition,
        val acts: (FeatureDefinition) -> List<Any>,
        val size: (FeatureDefinition) -> String,
    )

    private val kinds = listOf(
        Kind("fillet", BlendFeature(listOf(topFront), "2 mm", BlendShape.FILLET), ::blendInputs) {
            (it as BlendFeature).size
        },
        Kind("chamfer", BlendFeature(listOf(topFront), "2 mm", BlendShape.CHAMFER), ::blendInputs) {
            (it as BlendFeature).size
        },
        Kind("shell", ShellFeature("2 mm", listOf(FaceReference("F1.top"))), { (it as ShellFeature).open }) {
            (it as ShellFeature).thickness
        },
        Kind("draft", DraftFeature(listOf(FaceReference("F1.side0"))), { (it as DraftFeature).faces }) {
            (it as DraftFeature).angle
        },
    )

    private fun ComposeUiTest.pixel(session: Session, point: Vec3): Offset {
        val size = onNodeWithContentDescription("model view").fetchSemanticsNode().size
        return assertNotNull(session.view.camera.project(point, size.width, size.height)).pixel.let {
            Offset(it.x.toFloat(), it.y.toFloat())
        }
    }

    private fun ComposeUiTest.click(session: Session, point: Vec3, double: Boolean = false) {
        val view = onNodeWithContentDescription("model view")
        val at = pixel(session, point)
        mainClock.advanceTimeBy(CLICKS_APART)
        view.performMouseInput { moveTo(at) }
        waitForIdle()
        view.performMouseInput { if (double) doubleClick(at) else click(at) }
        waitForIdle()
    }

    /**
     * Where the size handle of the feature selected stands, on what it made: the foot of its first arrow; null for a
     * feature whose only handles place it, as a draft's neutral plane.
     */
    private fun handleFoot(session: Session): Vec3? = handlesShown(session)?.second?.firstOrNull { !it.free }?.at

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun aHandleLeavesTheModelUnderItItsDoubleClickAndItsContextsPicks() = runSkikoComposeUiTest(WINDOW) {
        var content by mutableStateOf<Session?>(null)
        setContent {
            content?.let { androidx.compose.runtime.key(it) { DittoScreen(androidx.compose.runtime.remember { Workspace(it) }) } }
        }
        for (kind in kinds) {
            val (part, feature) = Part().adding("block", block).first.adding(kind.name, kind.definition)
            val session = Session(part, kind.name)
            session.view.camera = session.view.camera.turnedTo(Vec3(1.0, -1.0, 1.0).normalized())
            session.view.select(Selection.Feature(feature))
            content = session
            waitForIdle()
            val definition = { session.part.feature(feature).definition }
            val size = kind.size(definition())
            assertEquals(emptyList(), session.evaluation.problems, kind.name)
            val foot = handleFoot(session)
            if (foot == null) assertNotNull(opening(session, session.view.selection)).invoke() else click(session, foot, double = true)
            assertEquals(feature, session.view.operation, "${kind.name}: a double click on its handle opens its context")
            assertNull(session.view.reaching, "${kind.name}: and waits for no target")
            val before = kind.acts(definition())
            // The block's top edge or side at x = 40, away from the handle.
            click(session, if (kind.definition is BlendFeature) Vec3(40.0, 20.0, 20.0) else Vec3(40.0, 20.0, 10.0))
            assertEquals(before.size + 1, kind.acts(definition()).size, "${kind.name}: a click beside it adds what is there")
            handleFoot(session)?.let { click(session, it) }?.also {
                assertNull(session.view.reaching, "${kind.name}: a click on the handle in its context is the context's")
                assertNotEquals(before.size + 1, kind.acts(definition()).size, "${kind.name}: it took away what is under the handle")
            }
            assertEquals(size, kind.size(definition()), "${kind.name}: the size never changed")
            assertTrue(session.evaluation.problems.isEmpty(), "${kind.name}: ${session.evaluation.problems}")
        }
    }
}

// Wide enough for the whole block between the panels.
private val WINDOW = Size(1440f, 900f)

private fun blendInputs(definition: FeatureDefinition): List<Any> = (definition as BlendFeature).let {
    it.edges + it.faces +
        it.bodies
}
