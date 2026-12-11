package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.ElementId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * docs/ux-standards.md §7: a selection group survives every change of edit context. Its picks are found again only in
 * what the context it was set in draws, so an edit made while another context is open, stepping back and forward, or
 * hiding what it holds never changes or empties it; selecting it from another context enters its own first.
 */
class GroupSurvivesContextTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)
    private val view = sample.view
    private val plate = sample.part.features.first { it.name == "plate" }.id

    // An edit that changes no volume: every group open to it is found again.
    private fun edit() = sample.add("plane", ConstructionFeature(Datum.Plane()))

    private fun holeWall(): Selection {
        selectHoleWall(sample)
        return view.selection
    }

    @Test
    fun aGroupKeepsItsPicksWhileAFeatureIsOpenInItsOwnContext() {
        val wall = holeWall()
        workspace.runKeys("Ctrl+1")
        // Open, the plate draws as it made it, without the hole: the wall is not there to be found.
        view.enter(null, plate)
        edit()
        view.steps.back()
        view.steps.forward()
        assertEquals(wall, sample.groupOf(1)?.picked, "not moved to the block's wall, nor gone")
        view.enter(null)
        edit()
        assertEquals(wall, sample.groupOf(1)?.picked, "back in the part, as it was set")
    }

    @Test
    fun aGroupSetInAFeaturesContextIsSelectedThereFromOutside() {
        view.enter(null, plate)
        val top = view.shown.faces.first { it.body == "F1" && it.name.value.endsWith(".top") }
        view.select(Selection.Faces(listOf(top)))
        val picked = view.selection
        workspace.runKeys("Ctrl+2")
        view.enter(null)
        edit()
        assertEquals(picked, sample.groupOf(2)?.picked, "left alone outside its context")
        workspace.runKeys("2")
        assertEquals(plate, view.operation, "its context entered")
        assertEquals(picked, view.selection)
        assertEquals(2, sample.groupShown)
    }

    @Test
    fun hidingWhatAGroupHoldsKeepsItInTheGroup() {
        val wall = holeWall()
        workspace.runKeys("Ctrl+3")
        view.setHidden(Showing(bodies = setOf(BodyId("F1"))), hide = true)
        edit()
        assertEquals(wall, sample.groupOf(3)?.picked)
        view.setHidden(Showing(bodies = setOf(BodyId("F1"))), hide = false)
        view.select(Selection.Empty)
        workspace.runKeys("3")
        assertEquals(wall, view.selection)
    }

    @Test
    fun aGroupOfPartsIsSelectedWithTheDocumentLookedAtWholeFromInsideThePart() {
        view.enterPart(null)
        view.select(Selection.Part(sample.active))
        workspace.runKeys("Ctrl+4")
        view.enterPart(sample.active)
        edit()
        assertEquals(Selection.Part(sample.active), sample.groupOf(4)?.picked)
        workspace.runKeys("4")
        assertFalse(view.inPart, "the document looked at whole")
        assertEquals(Selection.Part(sample.active), view.selection)
    }

    @Test
    fun aGroupSetInAnElementIsSelectedInItFromThePart() {
        val bracket = Session(BracketModel.document(), BracketModel.TITLE)
        val keys = Workspace(bracket)
        val boss = ElementId("E1")
        bracket.view.enter(boss)
        val disc = bracket.part.features.first { it.name == "disc" }.id
        val bottom = bracket.view.shown.faces.first { it.name.value.startsWith("${disc.value}.") }
        bracket.view.select(Selection.Faces(listOf(bottom)))
        val picked = bracket.view.selection
        keys.runKeys("Ctrl+5")
        bracket.view.enter(null)
        bracket.add("plane", ConstructionFeature(Datum.Plane()))
        bracket.view.steps.back()
        assertEquals(picked, bracket.groupOf(5)?.picked)
        bracket.view.enter(null)
        keys.runKeys("5")
        assertEquals(boss, bracket.view.editing, "the boss entered")
        assertEquals(picked, bracket.view.selection)
        keys.runKeys("5")
        assertEquals(boss, bracket.view.editing, "framed where it is")
    }

    @Test
    fun aGroupWhoseContextAnEditTookAwayIsThePartsFromThen() {
        sample.add("plane", ConstructionFeature(Datum.Plane()))
        val plane = sample.part.features.last().id
        view.enter(null, plane)
        view.select(Selection.Feature(plate))
        workspace.runKeys("Ctrl+6")
        view.enter(null)
        sample.delete(plane)
        assertTrue(view.inPart)
        assertEquals(EditContext.PART, sample.groupOf(6)?.setIn)
        workspace.runKeys("6")
        assertNull(view.operation, "nothing entered")
        assertEquals(Selection.Feature(plate), view.selection)
    }
}
