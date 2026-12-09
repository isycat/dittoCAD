package dittocad.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** An extrusion made to intersect from the inspector's Makes choice, as a user does it, off-screen. */
@OptIn(ExperimentalTestApi::class)
class IntersectTest {
    @Test
    fun theThroughHoleMadeAnIntersectionLeavesEachBodyTheHalfOfTheCylinderInsideIt() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onAllNodesWithTag(VOLUME_ROW)[2].performClick()
        onNode(hasContentDescription("Intersect") and !hasTestTag(VOLUME_ROW)).performClick()
        waitForIdle()
        val hole = session.part.feature(FeatureId("F3")).definition as ExtrudeFeature
        assertIs<Operation.Intersect>(hole.operation)
        assertEquals(emptyList(), session.evaluation.problems)
        // The hole's cylinder, radius 8 mm, stands on the plate's edge at x = 70: half of it lies in each body.
        val half = PI * 8.0 * 8.0 / 2 * 20.0
        listOf(BodyId("F1"), BodyId("F2/block")).forEach { body ->
            val volume = MassProperties.of(session.evaluation.solids.getValue(body)).volume
            assertTrue(abs(volume - half) < 1e-9 * half, "$body keeps $volume, not $half")
        }
        onAllNodesWithContentDescription("Intersect").fetchSemanticsNodes().let { assertTrue(it.isNotEmpty(), "its row's icon names it") }
    }

    @Test
    fun aCodeFeatureTakesTheSameMakesChoiceAsAnExtrusion() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onAllNodesWithTag(VOLUME_ROW)[1].performClick()
        onNode(hasContentDescription("Cut") and !hasTestTag(VOLUME_ROW) and !isButton).performClick()
        waitForIdle()
        val block = session.part.features.single { it.definition is CodeFeature }
        assertIs<Operation.Cut>(block.definition.operation)
        assertEquals(emptyList(), session.evaluation.problems)
        assertTrue(session.evaluation.bodies.keys.none { it.creator == block.id }, "a script that cuts makes no body of its own")
    }
}

// The operation's pill, not the Cut tool's button among the selection's tools, which shares its name.
private val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
