package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.FeatureOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Report 694. A problem found in what a feature made, though the feature was made (a plane set to cut a volume it does
 * not cross), can be read wherever it is shown: the status line's count opens the list of them, each its failure card;
 * the feature's row says it on its icon's tooltip; its inspector has the card at its foot; a marker's tooltip says it.
 */
@OptIn(ExperimentalTestApi::class)
class ProblemsReadableTest {
    private val plane = FeatureId("F2")

    /** A block, a plane across x = 10, and a block far off that the plane is set to cut, which it misses. */
    private fun session(): Session {
        val block = ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "10 mm"), "10 mm")
        val across = ConstructionFeature(Datum.Plane(SketchPlane.YZ, listOf("10 mm", "0 mm", "0 mm")))
        val far = ExtrudeFeature(ProfileDefinition.Rectangle("5 mm", "5 mm"), "5 mm", origin = listOf("40 mm", "0 mm", "0 mm"))
        val session = Session(
            listOf("block" to block, "plane" to across, "far" to far).fold(Part()) { part, (name, made) -> part.adding(name, made).first },
            "problems",
        )
        session.view.select(Selection.Rows(listOf(Selection.Feature(FeatureId("F3")), Selection.Feature(plane))))
        session.openCut()
        session.applyCut()
        assertTrue(BodyId("F3") in session.evaluation.bodies, "the far block is left whole")
        assertIs<FeatureOutcome.Done>(session.evaluation.outcomes[plane], "the plane is made")
        assertEquals(plane, session.evaluation.problems.single().feature)
        return session
    }

    @Test
    fun theStatusLinesCountOpensTheListOfProblemsEachItsCard() = uiTest {
        val session = session()
        session.view.select(Selection.Empty)
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onNode(hasText("problem", substring = true) and hasAnyAncestor(hasTestTag(STATUS_LINE)), useUnmergedTree = true).performClick()
        waitForIdle()
        onNode(hasTestTag(PROBLEMS_LIST)).assertExists()
        val inList = hasAnyAncestor(hasTestTag(PROBLEMS_LIST))
        onNode(hasTestTag(FAILURE_CARD) and inList, useUnmergedTree = true).assertExists()
        onNode(hasText("does not cross", substring = true) and inList, useUnmergedTree = true).assertExists()
    }

    @Test
    fun clickingAProblemInTheListPicksTheFeatureThatFailed() = uiTest {
        val session = session()
        session.view.select(Selection.Empty)
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onNode(hasText("problem", substring = true) and hasAnyAncestor(hasTestTag(STATUS_LINE)), useUnmergedTree = true).performClick()
        waitForIdle()
        onNode(hasTestTag(FAILURE_CARD) and hasAnyAncestor(hasTestTag(PROBLEMS_LIST)), useUnmergedTree = true).performClick()
        waitForIdle()
        assertEquals(Selection.Feature(plane), session.view.selection, "the plane is picked, not a volume")
        onNode(hasTestTag(PROBLEMS_LIST)).assertDoesNotExist()
    }

    @Test
    fun theFeaturesInspectorHasTheProblemAtItsFoot() = uiTest {
        val session = session()
        session.view.select(Selection.Feature(plane))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onNode(hasText(PROBLEMS)).assertExists()
        val inCard = hasAnyAncestor(hasTestTag(FAILURE_CARD))
        onNode(hasText("does not cross", substring = true) and inCard, useUnmergedTree = true).assertExists()
    }

    @Test
    fun theFeaturesRowAndAMarkerSayItInFull() {
        val session = session()
        val row = assertNotNull(session.rowProblem(session.part.feature(plane)), "its row marks it failed, its icon's tooltip saying why")
        assertTrue("does not cross" in row, row)
        val said = session.failureOf(session.evaluation.problems.single()).said()
        assertTrue(said.startsWith("Problem in plane: ") && "does not cross" in said && "move the plane" in said, said)
    }
}
