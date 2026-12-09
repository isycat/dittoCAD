package dittocad.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Two faces picked, one on each of two blocks: each face's arrow shows, and dragging either moves both faces, each by
 * its own block's numbers; nothing is written on the model to say which pick moves (docs/ux-standards.md §1, §3).
 */
@OptIn(ExperimentalTestApi::class)
class TwoFacesPickedTest {
    // Two 40 mm blocks, 20 tall, the second 14 mm past the first along X.
    private fun blocks(): Part = Part()
        .adding("first", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first
        .adding("second", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm", origin = listOf("54 mm", "0 mm", "0 mm")))
        .first

    private fun Session.top(feature: String): FaceKey =
        scene.faces.first { makerOf(it.face.name).value == feature && it.face.name.value == "$feature.top" }

    private fun Session.distance(feature: String) = (part.feature(FeatureId(feature)).definition as ExtrudeFeature).distance

    private fun Session.pickBothTops() = view.select(Selection.Faces(listOf(top("F1"), top("F2"))))

    @Test
    fun eachOfTwoPickedFacesShowsItsArrowAndDraggingEitherMovesBoth() {
        val session = Session(blocks(), "two")
        session.pickBothTops()
        val (maker, handles) = assertNotNull(handlesShown(session), "two picked faces show handles")
        assertEquals(2, handles.size, "an arrow on each face")
        assertEquals(2, handles.map { it.key }.distinct().size, "each lit and held on its own")
        val (onFirst, onSecond) = handles.sortedBy { it.at.x }
        session.dragTo(maker, checkNotNull(onSecond.drag(onSecond.length + 5.0)))
        assertEquals("25 mm" to "25 mm", session.distance("F1") to session.distance("F2"), "both tops move")
        session.pickBothTops()
        val again = assertNotNull(handlesShown(session)).let { (by, now) -> by to now.minBy { it.at.x } }
        session.dragTo(again.first, checkNotNull(again.second.drag(again.second.length - 4.0)))
        assertEquals("21 mm" to "21 mm", session.distance("F1") to session.distance("F2"), "by the first block's arrow too")
        assertEquals(onFirst.name, again.second.name)
    }

    @Test
    fun nothingIsWrittenOnTheModelForWhichPickMoves() = uiTest {
        val session = Session(blocks(), "two")
        session.pickBothTops()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onAllNodes(hasText("Moves") or hasText("Stays")).assertCountEquals(0)
        val handle = SemanticsMatcher("a drag handle") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("$DRAG_HANDLE:") ==
                true
        }
        onAllNodes(handle).assertCountEquals(2)
    }

    @Test
    fun aLockedArrowIsDrawnWithTheClosedLock() = uiTest {
        val part = Part().withParameter("t", "10 mm")
            .adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "t")).first
        val session = Session(part, "locked")
        session.view.select(session.top("F1"))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onAllNodes(hasContentDescription(LOCKED_SAYS, substring = true)).assertCountEquals(1)
    }
}
