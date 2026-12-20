package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import dittocad.kernel.geometry.Plane
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.FaceConstraintKind
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchPlane
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every row of the elements panel ends in the same room at the panel's edge, whatever it is and whatever its name or
 * kind (regression case 383): its eye, or its link where it has nothing of its own to hide, stands in one column down the
 * list.
 */
@OptIn(ExperimentalTestApi::class)
class RowEndsTest {
    private val bracket = Session(BracketModel.document(), BracketModel.TITLE).apply {
        add("deck", ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "5 mm"))))
    }

    @Test
    fun everyRowEndsInTheSameColumn() = uiTest {
        Workspace(bracket).let { made -> setContent { DittoScreen(made) } }
        val ends = onAllNodes(hasTestTag(ROW_END), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(ends.size >= 3, "a part, volumes and a plane: ${ends.size} rows")
        assertEquals(1, ends.map { it.boundsInRoot.right }.distinct().size, "one column: ${ends.map { it.boundsInRoot }}")
        assertEquals(1, ends.map { it.boundsInRoot.width }.distinct().size, "the same room on every row")
    }

    @Test
    fun anEditOfFacesOtherFeaturesMadeLeadsToThemAndShowsNoEye() = uiTest {
        // Faces of two volumes taken out at once: an edit with a row of its own, and no volume of its own to hide.
        val faces = listOf(FaceReference("F1.top"), FaceReference("F2.top"))
        val bracket = Session(BracketModel.document(), BracketModel.TITLE).part
        val session = Session(bracket.adding("gone", FaceDeleteFeature(faces)).first, "gone")
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        val edit = hasAnyAncestor(hasTestTag(VOLUME_ROW) and hasAnyDescendant(hasText("gone")))
        onAllNodes(hasContentDescription("Hide") and edit, useUnmergedTree = true).fetchSemanticsNodes().let {
            assertTrue(it.isEmpty(), "no eye that can never be used (report 473)")
        }
        onNode(hasTestTag(EDITED_LINK) and edit, useUnmergedTree = true).performClick()
        val picked = (session.view.selection as? Selection.Rows)?.rows?.toSet()
        assertEquals(setOf(Selection.Feature(FeatureId("F1")), Selection.Feature(FeatureId("F2"))), picked, "the volumes it edits")
    }
}
