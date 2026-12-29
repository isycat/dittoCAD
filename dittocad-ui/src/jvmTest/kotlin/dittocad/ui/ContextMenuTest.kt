package dittocad.ui

import dittocad.model.document.FeatureId
import dittocad.model.document.SketchFeature
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Each right-click menu holds only what acts on what it was opened on (owner reports 260 and 263): an item's menu its
 * own actions, the void's the view's commands and what can be made.
 */
class ContextMenuTest {
    // What is made from nothing. Box, cylinder and prism are left out: on a flat face they stand on it, the face's own.
    private val creates = setOf(
        SketchCommands.NEW_SKETCH,
        Commands.ADD_SPHERE,
        Commands.ADD_PLANE,
        Commands.ADD_LINE,
        Commands.ADD_POINT,
        Commands.NEW_ELEMENT,
    )
    private val views = setOf(Commands.FRAME_ALL, Commands.SHOW_ALL, Commands.CLEAR_SELECTION)

    private fun menuOf(pick: (Session) -> Selection): Set<String> {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val session = checkNotNull(workspace.front)
        session.view.select(pick(session))
        return menuGroups(workspace).flatten().map { it.id }.toSet()
    }

    @Test
    fun aSketchsMenuHoldsNoCreateOrViewCommands() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val session = checkNotNull(workspace.front)
        session.newSketch()
        session.view.sketch.open(null)
        val sketch = session.part.features.first { it.definition is dittocad.model.document.SketchFeature }.id
        session.view.select(Selection.Feature(sketch))
        val held = menuGroups(workspace).flatten().map { it.id }.toSet()
        assertTrue((held intersect creates).isEmpty(), "no create actions: $held")
        assertTrue((held intersect views).isEmpty(), "no view actions: $held")
    }

    @Test
    fun aVolumesMenuIsInGroupsTheToolsFirstAndDeleteAloneAtItsEnd() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        checkNotNull(workspace.front).view.select(Selection.Feature(FeatureId("F1")))
        val groups = menuGroups(workspace).map { group -> group.map { it.id } }
        assertEquals(
            listOf(MoveCommands.MOVE, MoveCommands.ROTATE, Commands.PATTERN, Commands.MIRROR, Commands.SHELL, Commands.CUT),
            groups.first().take(6),
        )
        assertTrue(groups[1].containsAll(listOf(Commands.RENAME, MoveCommands.SCALE, Commands.DUPLICATE)), "what it is: ${groups[1]}")
        assertEquals(listOf(Commands.HIDE, Commands.ISOLATE, Commands.FRAME_SELECTION), groups[2].take(3))
        assertEquals(listOf(Commands.DELETE), groups.last())
        val all = groups.flatten()
        assertEquals(workspace.selectionActions().map { it.id }.toSet(), all.toSet(), "none is left out")
        assertEquals(all.size, all.distinct().size, "none is listed twice")
    }

    @Test
    fun aVolumesAndAFacesMenusHoldOnlyTheirOwnActions() {
        listOf<(Session) -> Selection>(
            { Selection.Feature(FeatureId("F1")) },
            { it.scene.faces.first().let { face -> Selection.Faces(listOf(face)) } },
            { Selection.Part(it.active) },
        ).forEach { pick ->
            val held = menuOf(pick)
            assertTrue(held.isNotEmpty(), "something to do")
            assertTrue((held intersect creates).isEmpty() && (held intersect views).isEmpty(), "only the item's own: $held")
        }
    }

    @Test
    fun aFlatFacesMenuOffersTheSolidsThatStandOnItAndAVolumesDoesNot() {
        val solids = listOf(Commands.ADD_BOX, Commands.ADD_CYLINDER, Commands.ADD_PRISM)
        val onFace = menuOf { it.scene.faces.first().let { face -> Selection.Faces(listOf(face)) } }
        assertTrue(solids.all { it in onFace }, "$onFace")
        listOf<(Session) -> Selection>({ Selection.Feature(FeatureId("F1")) }, { Selection.Part(it.active) }).forEach { pick ->
            val held = menuOf(pick)
            assertTrue(solids.none { it in held }, "$held")
        }
    }

    @Test
    fun theVoidsMenuHoldsTheViewAndWhatCanBeMadeAndNothingOfAnItem() {
        val held = menuOf { Selection.Empty }
        assertTrue(Commands.FRAME_ALL in held && SketchCommands.NEW_SKETCH in held && Commands.ADD_BOX in held, "$held")
        assertTrue(Commands.HIDE !in held && Commands.CLEAR_SELECTION !in held, "nothing of an item: $held")
    }

    @Test
    fun anElementsMenuUngroupsItAsOneUndoLeavingWhatItHeldWhereItStood() {
        val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
        val bracket = checkNotNull(workspace.front)
        val boss = bracket.part.elements.single().id
        bracket.view.select(Selection.Element(boss))
        assertTrue(Commands.UNGROUP in menuGroups(workspace).flatten().map { it.id }, "in the element's menu")
        assertTrue(workspace.runCommand(Commands.UNGROUP))
        assertTrue(bracket.part.elements.isEmpty(), "the element gone")
        assertTrue(bracket.part.features.all { it.element == null }, "what it held at the part's own level")
        kotlin.test.assertEquals("Ungroup boss", bracket.undoSteps.first())
        assertTrue(workspace.runCommand(Commands.UNDO))
        kotlin.test.assertEquals(listOf(boss), bracket.part.elements.map { it.id }, "one undo puts it back")
    }

    @Test
    fun aPickedFacesVolumeAndTheElementsRoundItHoldThePick() {
        val bracket = Session(BracketModel.document(), BracketModel.TITLE)
        val boss = bracket.part.elements.single().id
        val disc = FeatureId("F2")
        val face = bracket.scene.faces.first { dittocad.model.evaluation.makerOf(it.face.name) == disc }
        bracket.view.select(Selection.Faces(listOf(face)))
        // Outside it, the boss is one solid: it holds the pick, none of its children does (owner, 2026-11-20).
        assertTrue(!bracket.holdsPick(Selection.Feature(disc)), "not its child")
        assertTrue(bracket.holdsPick(Selection.Element(boss)), "the element it is one solid of")
        assertTrue(!bracket.holdsPick(Selection.Feature(FeatureId("F1"))), "not another volume")
        bracket.view.enter(boss)
        val inside = bracket.scene.faces.first { dittocad.model.evaluation.makerOf(it.face.name) == disc }
        bracket.view.select(Selection.Faces(listOf(inside)))
        assertTrue(bracket.holdsPick(Selection.Feature(disc)), "inside it, its volume")
    }
}
