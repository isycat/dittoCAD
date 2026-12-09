package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dittocad.kernel.check.MassProperties
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An extrusion set to run without end from the inspector, as a user does it, off-screen. */
@OptIn(ExperimentalTestApi::class)
class ExtentTest {
    @Test
    fun theThroughHoleRunWithoutEndDownwardCutsWhatItsDistanceCut() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val before = session.evaluation.solids.mapValues { MassProperties.of(it.value).volume }
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onAllNodesWithTag(VOLUME_ROW)[2].performClick()
        onNodeWithText("Infinite").performClick()
        onNodeWithText("Against").performClick()
        waitForIdle()
        val hole = session.part.feature(FeatureId("F3")).definition as ExtrudeFeature
        assertEquals(Extent.ThroughAll(Direction.AGAINST), hole.extent)
        assertEquals(emptyList(), session.evaluation.problems)
        before.forEach { (body, volume) ->
            val now = MassProperties.of(session.evaluation.solids.getValue(body)).volume
            assertTrue(abs(now - volume) < 1e-9 * volume, "$body: $now, not $volume as the 40 mm cut left it")
        }
    }

    @Test
    fun aConstructionPlaneIsWhatTheHoleCanRunUpTo() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        session.add("plane", ConstructionFeature(Datum.Plane()))
        val plane = session.part.features.last()
        assertEquals(ConstructionFeature(Datum.Plane()), plane.definition, "a plane through the origin, parallel to XY")
        // The plane, built on nothing, is listed at the top: the hole's row is found by its name.
        onNode(hasTestTag(VOLUME_ROW) and hasText("through hole")).performClick()
        onNodeWithText("Up to").performClick()
        waitForIdle()
        val hole = session.part.feature(FeatureId("F3")).definition as ExtrudeFeature
        assertEquals(Extent.UpTo(plane.id), hole.extent)
        assertEquals(emptyList(), session.evaluation.problems, "the hole runs down from 30 mm to the plane at 0")
    }
}
