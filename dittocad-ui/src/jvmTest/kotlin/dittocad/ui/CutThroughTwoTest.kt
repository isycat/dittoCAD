package dittocad.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.TargetReason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The reference brief, in the app: one extrusion that cuts, carried through two volumes, cuts both and stays one cut to
 * edit; the volumes it cuts are found from where it stands, and any of them is kept out, and let in again, by hand.
 */
@OptIn(ExperimentalTestApi::class)
class CutThroughTwoTest {
    private val left = BodyId("F1")
    private val right = BodyId("F2")
    private val far = BodyId("F3")

    /** Two 40 x 40 x 20 blocks 10 apart, and a third well away from both. */
    private fun blocks(): Session {
        val block = ProfileDefinition.Rectangle("40 mm", "40 mm")
        val part = Part().adding("left", ExtrudeFeature(block, "20 mm")).first
            .adding("right", ExtrudeFeature(block, "20 mm", origin = listOf("50 mm", "0 mm", "0 mm"))).first
            .adding("far", ExtrudeFeature(block, "20 mm", origin = listOf("200 mm", "0 mm", "0 mm"))).first
        return Session(part, "blocks")
    }

    private fun Session.volumeOf(body: BodyId) = MassProperties.of(evaluation.solids.getValue(body)).volume

    private fun Session.cutBy(cut: FeatureId) = checkNotNull(evaluation.targetsOf(cut)).targets

    /** A 20 x 20 x 20 box that cuts, made by its command and carried to stand across the gap, 5 into each block. */
    private fun Session.cutAcross(): FeatureId {
        assertTrue(Workspace(this).runCommand(Commands.CUT_BOX))
        val cut = part.features.last().id
        assertEquals(listOf(left), cutBy(cut), "made at the origin, inside the left block alone")
        dragTo(cut, listOf(Change(Target.Origin(0), "35 mm")))
        return cut
    }

    private fun ComposeUiTest.says(volume: BodyId, why: String) {
        onNode(hasText(why) and hasAnyAncestor(hasTestTag("$ACTS_ON:${volume.value}")), useUnmergedTree = true).assertExists()
    }

    @Test
    fun oneCutCarriedAcrossTwoVolumesCutsBothAndStaysOneRowWithOneToolVolume() {
        val session = blocks()
        val cut = session.cutAcross()
        assertEquals(listOf(left, right), session.cutBy(cut), "found from where it stands")
        assertEquals(BLOCK - 5 * 20 * 20, session.volumeOf(left), 1e-6)
        assertEquals(BLOCK - 5 * 20 * 20, session.volumeOf(right), 1e-6)
        assertEquals(BLOCK, session.volumeOf(far), 1e-6)
        assertEquals(emptyList<Any>(), session.evaluation.problems)
        assertEquals(4, session.listed(null).size, "the three blocks and one cut")
        session.view.select(Selection.Feature(cut))
        assertEquals(listOf(Session.TOOL + cut.value), session.view.drawing.tools.map { it.id }, "its one tool volume, drawn")
    }

    @Test
    fun inTheCutsEditContextTheVolumesItCutsAreMarkedAndAClickKeepsOneOutOrLetsItIn() {
        val session = blocks()
        val cut = session.cutAcross()
        session.view.enter(null, cut)
        val marked = { session.contextFaces().map { BodyId(it.body) }.toSet() }
        assertEquals(setOf(left, right), marked(), "both volumes it cuts, and not the one far away")
        session.toggleInput(cut, Input.Target(right))
        assertEquals(listOf(left), session.cutBy(cut), "kept out")
        assertEquals(BLOCK, session.volumeOf(right), 1e-6)
        assertEquals(setOf(left), marked())
        session.toggleInput(cut, Input.Target(right))
        assertEquals(listOf(left, right), session.cutBy(cut), "let in again")
        assertEquals(setOf(left, right), marked())
    }

    @Test
    fun aCutsRowSaysWhenMovingAVolumeElsewhereChangesWhatItCuts() {
        val session = blocks()
        val cut = session.cutAcross()
        val row = { session.targetChangeOf(cut)?.let { session.retargetedWords(session.part.feature(cut), it) } }
        assertEquals(null, row(), "made and carried by hand: what it cuts is what was asked")
        // The right block carried away, the cut never touched: its row says what it no longer cuts.
        session.dragTo(right.creator, listOf(Change(Target.Origin(0), "120 mm")))
        assertEquals(listOf(left), session.cutBy(cut))
        assertEquals("no longer cuts \"right\"", row())
        // Carried back, it cuts both again: nothing changed, nothing said.
        session.dragTo(right.creator, listOf(Change(Target.Origin(0), "50 mm")))
        assertEquals(listOf(left, right), session.cutBy(cut))
        assertEquals(null, row())
        // The cut moved itself, off the right block: what it cuts now is what the user asked for.
        session.dragTo(right.creator, listOf(Change(Target.Origin(0), "120 mm")))
        session.dragTo(cut, listOf(Change(Target.Origin(0), "30 mm")))
        assertEquals(null, row())
        // The right block carried into it: its row says what it cuts now that it did not.
        session.dragTo(right.creator, listOf(Change(Target.Origin(0), "45 mm")))
        assertEquals(listOf(left, right), session.cutBy(cut))
        assertEquals("now cuts \"right\" too", row())
    }

    @Test
    fun aNegativeDistanceCutsDownFromWhereItStandsAndComputesTheCutAlone() {
        val session = blocks()
        val cut = session.cutAcross()
        session.dragTo(cut, listOf(Change(Target.Origin(2), "20 mm")))
        assertEquals(emptyList(), session.cutBy(cut), "standing on top of the blocks, it meets neither")
        assertTrue(session.meetsNothing(session.part.feature(cut)), "and its row says so")
        val computed = session.featuresComputed
        session.dragTo(cut, listOf(Change(Target.Size(SizeField.DISTANCE), "-10 mm")))
        assertEquals(listOf(left, right), session.cutBy(cut), "downwards, into both")
        assertTrue(!session.meetsNothing(session.part.feature(cut)))
        assertEquals(BLOCK - 5 * 20 * 10, session.volumeOf(left), 1e-6)
        assertEquals(BLOCK - 5 * 20 * 10, session.volumeOf(right), 1e-6)
        assertEquals(1, session.featuresComputed - computed, "the cut alone is made again")
        assertEquals(emptyList<Any>(), session.evaluation.problems)
        // Carried away from the right block, it lets go of it without being told to.
        session.dragTo(cut, listOf(Change(Target.Origin(0), "10 mm")))
        assertEquals(listOf(left), session.cutBy(cut))
        assertEquals(BLOCK, session.volumeOf(right), 1e-6)
    }

    @Test
    fun aVolumeIsKeptOutOfTheCutAndLetInAgainFromTheInspector() = uiTest {
        val session = blocks()
        val cut = session.cutAcross()
        session.view.select(Selection.Feature(cut))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onNode(switchOf(left.value), useUnmergedTree = true).assertIsOn()
        onNode(switchOf(right.value), useUnmergedTree = true).assertIsOn()
        onNodeWithTag("$ACTS_ON:${far.value}").assertDoesNotExist()
        val steps = session.undoSteps.size
        onNode(switchOf(right.value), useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertEquals(listOf(left), session.cutBy(cut))
        assertEquals(TargetReason.EXCLUDED, session.evaluation.targetsOf(cut)?.decisions?.single { it.body == right }?.reason)
        assertEquals(BLOCK, session.volumeOf(right), 1e-6)
        assertEquals(steps + 1, session.undoSteps.size, "one change to undo")
        onNode(switchOf(right.value), useUnmergedTree = true).assertIsOff()
        // Kept out, it stays out wherever the cut is carried over it.
        session.dragTo(cut, listOf(Change(Target.Origin(0), "38 mm")))
        waitForIdle()
        assertEquals(listOf(left), session.cutBy(cut))
        onNode(switchOf(right.value), useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertEquals(listOf(left, right), session.cutBy(cut), "let in again, where it stands decides")
        assertEquals(BLOCK - 8 * 20 * 20, session.volumeOf(right), 1e-6)
        assertEquals(emptyList<Any>(), session.evaluation.problems)
    }

    @Test
    fun eachVolumeSaysWhyTheCutActsOnItOrNotAndOneOnlyTouchedIsLetInByHand() = uiTest {
        val session = blocks()
        val cut = session.cutAcross()
        // Carried to end on the right block's face: into the left block, touching the right one.
        session.dragTo(cut, listOf(Change(Target.Origin(0), "30 mm")))
        session.view.select(Selection.Feature(cut))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        says(left, "Overlaps")
        says(right, "Only touches")
        onNode(switchOf(right.value), useUnmergedTree = true).assertIsOff()
        onNode(switchOf(right.value), useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertEquals(listOf(left, right), session.cutBy(cut), "let in by hand")
        says(right, "Switched on by you")
        onNode(switchOf(left.value), useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        says(left, "Switched off by you")
        onNode(switchOf(right.value), useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        says(right, "Only touches")
        assertEquals(emptyList<BodyId>(), session.cutBy(cut))
    }

    private companion object {
        const val BLOCK = 40.0 * 40.0 * 20.0
    }
}
