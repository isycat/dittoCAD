package dittocad.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Joining
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Report 623. Several parts picked show the settings they share, mixed where they differ, and a change sets every one
 * of them in one step.
 */
@OptIn(ExperimentalTestApi::class)
class BatchSettingsTest {
    private val ids = listOf(PartId("P1"), PartId("P2"), PartId("P3"))

    // Three cubes side by side, each sized by a width of its own.
    private fun session(): Session {
        val cube = ExtrudeFeature(ProfileDefinition.Rectangle("width", "10 mm"), "10 mm")
        val document = (2..3).fold(
            Document().updatingPart(ids[0]) {
                it.withParameter("width", "10 mm").adding("cube", cube).first
            },
        ) { built, _ ->
            built.addingPart("Cube").let { (next, id) ->
                next.updatingPart(id) { it.withParameter("width", "10 mm").adding("cube", cube).first }
            }
        }.let {
            Joining.placing(
                it,
                mapOf(
                    ids[1] to Transform.translation(Vec3(20.0, 0.0, 0.0)),
                    ids[2] to Transform.translation(Vec3(40.0, 0.0, 0.0)),
                ),
            )
        }
        return Session(document, "batch").also {
            it.view.enterPart(null)
            it.view.select(Selection.Rows(ids.map(Selection::Part)))
        }
    }

    @Test
    fun aMixedSwitchShowsAndOneClickSetsEveryPartInOneStep() = uiTest {
        val session = session()
        session.ignoreOverlaps(ids[0], true)
        session.view.select(Selection.Rows(ids.map(Selection::Part)))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        assertEquals(
            1,
            onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, MIXED), useUnmergedTree = true)
                .fetchSemanticsNodes().size,
            "mixed: one of three ignores its overlaps",
        )
        onAllNodesWithTag(SKIP_OVERLAP_CHECK)[0].performClick()
        waitForIdle()
        assertTrue(ids.all { session.document.part(it).ignoreOverlaps }, "all three")
        // Named for the parts it changed: the first had it on already.
        assertEquals("Skip overlaps on 2 parts", session.undoSteps.first())
        session.undo()
        assertEquals(listOf(true, false, false), ids.map { session.document.part(it).ignoreOverlaps }, "one undo, all as they were")
    }

    @Test
    fun aParameterAllPartsHaveIsSetOnAllInOneStep() {
        val session = session()
        session.setParameterOnAll(session.holdersOf(ids.map(Selection::Part)), "width", "12 mm")
        assertTrue(ids.all { id -> session.document.part(id).parameters.single { it.name == "width" }.expression == "12 mm" })
        assertEquals("Set width on 3 parts", session.undoSteps.first())
        session.undo()
        assertTrue(ids.all { id -> session.document.part(id).parameters.single { it.name == "width" }.expression == "10 mm" })
    }

    @Test
    fun anInstanceStandsForItsSourceOnce() {
        val session = session()
        session.instancePart(ids[1])
        val instance = session.document.parts.single { it.link?.source == ids[1] }.id
        val holders = session.holdersOf(listOf(Selection.Part(ids[1]), Selection.Part(instance), Selection.Part(ids[2])))
        assertEquals(listOf(Holder.OfPart(ids[1]), Holder.OfPart(ids[2])), holders)
    }
}
