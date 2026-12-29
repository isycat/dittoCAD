package dittocad.ui

import dittocad.kernel.geometry.Line
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * docs/ux-standards.md §14: the palette lists only what can run where the window is, and the right-click menu only what
 * fits what was clicked (owner, 2026-11-18). The bar's offers are SelectionOffersTest's.
 */
class MenuFitTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)

    private fun menu() = workspace.selectionActions().map { it.id }.toSet()

    private fun bar() = workspace.offers.now(workspace).map { it.first.id }.toSet()

    private fun palette() = paletteCommands(workspace).map { it.id }.toSet()

    @Test
    fun theHomeTabsPaletteListsOnlyWhatCanRunThere() {
        workspace.show(Tab.Start)
        val listed = palette()
        val wanted = setOf(Commands.NEW_TAB, Commands.NEW_DOCUMENT, Commands.SETTINGS)
        assertTrue(listed.containsAll(wanted), "the window's own commands: $listed")
        val never = setOf(
            Commands.ADD_PART, Commands.UNDO, Commands.REDO, Commands.SAVE, Commands.SAVE_AS, Commands.EXPORT,
            Commands.CLOSE_TAB, Commands.IMPORT_DOCUMENT, Commands.REFRESH_IMPORTS, Commands.OPEN_IMPORTED,
        )
        assertEquals(emptySet(), listed intersect never, "nothing that cannot run on the home tab")
        assertTrue(paletteCommands(workspace).all { it.available(workspace) }, "nothing greyed out")
    }

    @Test
    fun aPartsPaletteListsOnlyWhatCanRunNow() {
        val listed = paletteCommands(workspace)
        assertTrue(listed.all { it.available(workspace) }, "nothing greyed out")
        assertFalse(Commands.UNDO in listed.map { it.id }, "nothing to undo yet")
        assertTrue(Commands.ADD_PART in listed.map { it.id }, "a part can be added")
    }

    @Test
    fun moveUpAndDownAreKeysOnly() {
        sample.view.select(Selection.Feature(FeatureId("F2")))
        val ids = setOf(RowCommands.MOVE_UP, RowCommands.MOVE_DOWN)
        assertEquals(emptySet(), menu() intersect ids, "not on the menu")
        assertEquals(emptySet(), bar() intersect ids, "not on the bar")
        assertTrue(RowCommands.MOVE_UP in palette(), "in the palette, as it can run")
        assertEquals("Alt+Up", workspace.keymap.keysFor(RowCommands.MOVE_UP))
        assertTrue(workspace.runCommand(RowCommands.MOVE_UP), "and run by its key")
    }

    @Test
    fun aWholeVolumeIsNotOfferedBlendsAndItsEdgesAre() {
        val blends = setOf(Commands.FILLET, Commands.CHAMFER)
        sample.view.select(Selection.Feature(FeatureId("F1")))
        assertTrue(Commands.SHELL in menu(), "a shell hollows it whole (report 645)")
        assertEquals(emptySet(), menu() intersect blends, "not beside a volume's row")
        assertEquals(emptySet(), bar() intersect blends)
        assertTrue(palette().containsAll(blends), "still in the palette for it")
        sample.view.select(Selection.Body(BodyId("F1")))
        assertEquals(emptySet(), menu() intersect blends, "not beside a volume picked on the model")
        val edge = Pickables(sample.view.shown).edges.map {
            it.key
        }.first { it.body == "F1" && it.edge.curve is Line && it.faces.size == 2 }
        sample.view.select(Selection.Edges(listOf(edge)))
        assertEquals(setOf(Commands.FILLET), menu() intersect blends, "an edge offers the one tool for both")
        assertEquals(setOf(Commands.FILLET), bar() intersect blends)
        assertTrue(palette().containsAll(blends), "each by its own name in the palette")
    }

    @Test
    fun whatTheInspectorSetsAndCopyAsInstanceAreOnTheMenuNotTheBar() {
        sample.view.select(Selection.Part(sample.active))
        assertTrue(menu().containsAll(setOf(PART_MATERIAL, INSTANCE, Commands.RENAME)), "on the part's menu: ${menu()}")
        assertEquals(emptySet(), bar() intersect setOf(PART_MATERIAL, INSTANCE, Commands.RENAME), "not on its bar")
    }
}
