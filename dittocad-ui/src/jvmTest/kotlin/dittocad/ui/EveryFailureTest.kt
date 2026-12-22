package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.DraftFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import dittocad.model.document.TargetScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The reference brief, readable diagnostics: whatever fails, a row says so and why in the user's own words, and the model
 * shows where: at the problem's own faces or points, else where the element that failed is at work.
 */
@OptIn(ExperimentalTestApi::class)
class EveryFailureTest {
    /** Where a failure shows on the model: at a point, on faces lit, or, with nothing of it there, nowhere. */
    private enum class Where { POINT, FACES, NOWHERE }

    private fun edge(first: String, second: String) = EdgeReference(FaceReference(first), FaceReference(second))

    private val small = ProfileDefinition.Rectangle("10 mm", "10 mm")
    private val beside = listOf("0 mm", "60 mm", "0 mm")
    private val gone = FeatureId("F9")
    private val lost = Operation.Cut(TargetScope(include = listOf(BodyId("F9"))))

    /** One element that fails, by what is wrong with it, each put on a block with a post beside it, and where it shows. */
    private val failing: Map<String, Pair<FeatureDefinition, Where>> = mapOf(
        "a fillet too large" to (BlendFeature(listOf(edge("F1.side0", "F1.top"), edge("F1.side2", "F1.top")), "300 mm") to Where.POINT),
        "a fillet of an edge that is gone" to (BlendFeature(listOf(edge("F9.side0", "F9.top")), "2 mm") to Where.NOWHERE),
        "a fillet whose size has no value" to (BlendFeature(listOf(edge("F1.side0", "F1.top")), "roundness") to Where.FACES),
        "a shell whose walls have no value" to (ShellFeature("thickness", open = listOf(FaceReference("F1.top"))) to Where.FACES),
        "a cut of a volume that is gone" to
            (ExtrudeFeature(small, "20 mm", origin = beside, operation = lost) to Where.POINT),
        "an extrusion whose height has no value" to (ExtrudeFeature(small, "tall", origin = beside) to Where.POINT),
        "an extrusion of a sketch that is gone" to (ExtrudeFeature(ProfileDefinition.Sketched(gone), "10 mm") to Where.NOWHERE),
        "a script that makes nothing" to (CodeFeature("volume(\"b\", box(0.mm, 30.mm, 20.mm))\n", origin = beside) to Where.POINT),
        // A face pushed right through its block names the face it moved (696fd27): it lights that face.
        "a face moved through its block" to (FaceMoveFeature(FaceReference("F1.top"), "-25 mm") to Where.FACES),
        // A face lying along the neutral plane crosses it nowhere: the refusal names the face, which lights.
        "a draft of a face along its neutral plane" to (DraftFeature(listOf(FaceReference("F1.top"))) to Where.FACES),
        "a repeat of what is gone" to (PatternFeature(gone, Placement.Along()) to Where.NOWHERE),
        "a mirror of what is gone" to (MirrorFeature(gone) to Where.NOWHERE),
    )

    private fun session(what: String): Session {
        val part = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
            .adding("post", ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "20 mm", origin = listOf("80 mm", "0 mm", "0 mm"))).first
            .adding("failing", failing.getValue(what).first).first
        return Session(part, what)
    }

    private fun misworded(text: String) = NEVER_WORDS.filter { Regex("\\b$it\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) }

    @Test
    fun everyFailureSaysWhatAndWhyInTheUsersWordsOnARowAndShowsWhereOnTheModel() {
        failing.forEach { (what, case) ->
            val session = session(what)
            val failed = session.part.features.last()
            // A feature only paused on a face gone is no failure on the model: its card is a warning (regression case 693).
            val failure = session.failureOf(session.evaluation.problems.single())
            assertEquals(if (failure.paused) "failing is paused" else "failing failed", failure.what, what)
            assertEquals(!failure.paused, session.failures().any { it.feature == failed.id }, what)
            val why = checkNotNull(failure.why?.takeIf { it.isNotBlank() }) { "$what says no why" }
            val said = listOfNotNull(failure.what, why, failure.hint) + failure.fixes.map { it.label }
            assertEquals(emptyList(), said.flatMap { text -> misworded(text).map { "\"$text\" says $it" } }, what)
            val shown = session.view.shown.faces.mapTo(HashSet()) { it.face.name }
            val where = when {
                failure.at.isNotEmpty() -> Where.POINT
                failure.faces.any { it in shown } -> Where.FACES
                else -> Where.NOWHERE
            }
            assertEquals(case.second, where, what)
            assertEquals(why, session.rowProblem(failed), what)
            assertEquals(null, session.rowProblem(session.part.features[1]), "$what: the post beside it says nothing")
        }
    }

    @Test
    fun whereAFailureIsIsLookedForOnceHoweverOftenItIsAsked() {
        val session = session("a fillet whose size has no value")
        session.failures()
        assertEquals(1, session.works.searches)
        repeat(ASKED) {
            session.failures()
            session.failedFaces()
        }
        assertEquals(1, session.works.searches, "the same evaluation, the same scene: nothing looked for again")
        session.undo()
        session.redo()
        session.failures()
        assertTrue(session.works.searches <= 2, "once more for the model made again")
    }

    @Test
    fun aRowThatCannotGoWhereItWasPutIsShownWhereItIsOnTheModel() {
        val session = session("a fillet whose size has no value")
        val fillet = session.part.features.last()
        session.update(fillet.id) { it.copy(definition = (it.definition as BlendFeature).copy(size = "2 mm")) }
        assertEquals(emptyList(), session.failures())
        session.view.select(Selection.Feature(fillet.id))
        val workspace = Workspace(session)
        // Up past the post it goes; up past its block it cannot.
        assertTrue(workspace.runCommand(RowCommands.MOVE_UP))
        assertTrue(workspace.runCommand(RowCommands.MOVE_UP))
        val refused = session.failures().single()
        assertEquals("That was not done", refused.what)
        assertEquals("\"failing\" comes after \"block\", which it builds on", refused.why)
        val made = highlightedFaces(session, Selection.Feature(fillet.id)).mapTo(HashSet()) { it.face.name }
        assertTrue(made.isNotEmpty() && refused.faces == made, "the fillet's own faces, lit")
    }

    @Test
    fun aFailureInsideAFoldedElementAndOneOfAFaceEditShowOnTheRowsThereAre() = uiTest {
        val inside = session("a fillet whose size has no value")
        val (grouped, group) = inside.part.addingElement("holder")
        inside.change(grouped)
        inside.change(checkNotNull(inside.part.movingInto(Selection.Feature(FeatureId("F1")), group)))
        inside.change(checkNotNull(inside.part.movingInto(Selection.Feature(FeatureId("F3")), group)))
        inside.view.select(Selection.Empty)
        Workspace(inside).let { made -> setContent { DittoScreen(made) } }
        val why = "failing: radius 'roundness': 'roundness' is not defined"
        assertEquals(why, inside.rowProblem(group))
        onNode(hasTestTag(ELEMENT_ROW) and hasText(why)).assertExists()
        onAllNodesWithTag(FAILURE_MARKER).assertCountEquals(1)
    }

    @Test
    fun aFailedFaceEditShowsOnItsOwnRowAndAProblemThatNamesNoPlaceHasAMarker() = uiTest {
        val moved = session("a face moved through its block")
        moved.view.select(Selection.Empty)
        Workspace(moved).let { made -> setContent { DittoScreen(made) } }
        // A face edit has its own row (report 659), and its problem is its own, not its volume's.
        onNode(hasTestTag(VOLUME_ROW) and hasText("failing", substring = true)).assertExists()
        onNode(hasTestTag(VOLUME_ROW) and hasText("block") and hasText("failing:", substring = true)).assertDoesNotExist()
        onAllNodesWithTag(FAILURE_MARKER).assertCountEquals(1)
    }

    @Test
    fun aProblemThatNamesNoPlaceIsMarkedWhereItsElementIsAtWork() = uiTest {
        val listed = session("a cut of a volume that is gone")
        listed.view.select(Selection.Empty)
        val failure = listed.failures().single()
        assertEquals("a volume it is set to act on is no longer there", failure.why)
        assertTrue(listed.evaluation.problems.single().let { it.at.isEmpty() && it.faces.isEmpty() }, "the problem names no place")
        Workspace(listed).let { made -> setContent { DittoScreen(made) } }
        onAllNodesWithTag(FAILURE_MARKER).assertCountEquals(1)
    }

    private companion object {
        const val ASKED = 5
    }
}
