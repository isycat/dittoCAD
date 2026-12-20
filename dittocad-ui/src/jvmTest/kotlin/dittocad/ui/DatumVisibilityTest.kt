package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchPlane
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Construction geometry hides and shows as any element does (regression case 268), and shows only inside the edit context
 * of the part and the element that hold it (269).
 */
@OptIn(ExperimentalTestApi::class)
class DatumVisibilityTest {
    private val bracket = Session(BracketModel.document(), BracketModel.TITLE)

    private fun place(name: String): FeatureId {
        bracket.add(name, ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "5 mm"))))
        return bracket.part.features.last().id
    }

    private fun shown(datum: FeatureId) = datum in shownDatums(bracket)

    @Test
    fun aPlaneHidesAndShowsFromItsRowAndFromTheHideCommand() = uiTest {
        val deck = place("deck")
        Workspace(bracket).let { made -> setContent { DittoScreen(made) } }
        assertTrue(shown(deck))
        // Its row's eye, as any element's.
        onNode(hasContentDescription("Hide") and inRowOf("deck"), useUnmergedTree = true).performClick()
        assertTrue(deck in bracket.view.hiddenDatums, "hidden from its row")
        // Hidden and still selected, it is drawn faint, so what is picked is seen (report 581).
        assertTrue(shown(deck), "selected, a hidden plane is drawn")
        assertEquals(
            Selection.Feature(deck),
            bracket.view.selection,
            "a hidden plane stays selected, so the hide key shows it again (report 264)",
        )
        onNode(hasContentDescription("Show") and inRowOf("deck"), useUnmergedTree = true).performClick()
        assertTrue(shown(deck), "shown again from its row")
        // Selected and hidden as a volume is, then every hidden thing shown again.
        bracket.view.select(Selection.Feature(deck))
        bracket.view.setHidden(bracket.view.shownBy(bracket.view.selection), true)
        bracket.view.pointing = null
        bracket.view.select(Selection.Empty)
        assertFalse(shown(deck), "hidden, and neither selected nor pointed at")
        assertTrue(bracket.view.hidesAny)
        bracket.view.showAll()
        assertTrue(shown(deck), "shown with everything else")
    }

    @Test
    fun hidingAnElementHidesTheConstructionGeometryInIt() {
        val boss = bracket.part.elements.single().id
        bracket.view.enter(boss)
        val inside = place("inside")
        bracket.view.enter(null)
        val all = bracket.view.datumsOf(Selection.Element(boss))
        assertEquals(setOf(inside), all, "the element holds its plane")
        bracket.view.enter(boss)
        bracket.view.setHidden(Showing(bracket.bodiesMadeIn(boss), all), true)
        // The element opened is selected, so what it holds is drawn faint till nothing is (report 581).
        bracket.view.select(Selection.Empty)
        assertFalse(shown(inside), "hidden with the element")
    }

    @Test
    fun aPlaneShowsOnlyInTheEditContextOfThePartAndTheElementHoldingIt() {
        val atPart = place("at the part")
        val boss = bracket.part.elements.single().id
        bracket.view.enter(boss)
        val inBoss = place("in the boss")
        assertTrue(shown(inBoss), "in its element's context")
        assertTrue(shown(atPart), "the part's own, while one of its elements is edited")
        bracket.view.enter(null)
        assertFalse(shown(inBoss), "outside its element's context")
        assertTrue(shown(atPart), "in its part's context")
        bracket.view.enterPart(null)
        assertFalse(shown(atPart), "the document looked at whole, outside every part's context")
    }

    /** In the elements panel's row of the volume or construction geometry named [name]. */
    private fun inRowOf(name: String) = hasAnyAncestor(hasTestTag(VOLUME_ROW) and hasAnyDescendant(hasText(name)))
}
