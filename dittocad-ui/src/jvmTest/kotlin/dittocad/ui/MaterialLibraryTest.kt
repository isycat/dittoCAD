package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.unit.dp
import dittocad.exchange.step.Colour
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.Material
import dittocad.model.exchange.StepDocuments
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Materials are saved by name in the material popup, kept between runs, put on what is picked with a click or a command,
 * renamed and deleted; the document keeps only each material's values, never the library.
 */
@OptIn(ExperimentalTestApi::class)
class MaterialLibraryTest {
    private val red = Colour(200, 30, 40)
    private val gold = Material(Colour(212, 175, 55), metallic = 1.0, roughness = 0.3)

    private fun session(count: Int): Session {
        val solids = (0 until count).map { i ->
            val placed = Frame(Vec3(20.0 * i, 0.0, 0.0), Vec3.X, Vec3.Y)
            StepSolid("block$i", Solids.box(Vec3(10.0, 4.0, 2.0), "block$i", placed).orThrow(), red)
        }
        val text = StepExport.write("blocks", solids, "2026-11-11T00:00:00")
        return Session(StepDocuments.read(text, "blocks.step").document, "blocks")
    }

    private val savedRows = SemanticsMatcher("a saved material's row") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("$MATERIAL_SAVED:") == true
    }

    private fun Session.materials(): List<Material?> = part.features.map { it.material }

    @Test
    fun aMaterialIsSavedPickedRenamedAndDeletedInThePopup() = uiTest {
        val session = session(1)
        val workspace = Workspace(session)
        val body = BodyId.of(session.part.features.single().id)
        workspace.materials.save("Gold", gold)
        session.view.select(Selection.Body(body))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onNodeWithContentDescription("Material ${red.hex}").performClick()
        waitForIdle()

        // Picked: the volume takes its values, as one edit.
        onNodeWithTag("$MATERIAL_SAVED:Gold").performClick()
        waitForIdle()
        assertEquals(listOf<Material?>(gold), session.materials())
        onNodeWithTag(APP_ROOT).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        session.undo()
        waitForIdle()
        assertEquals(listOf<Material?>(null), session.materials())
        onNodeWithContentDescription("Material ${red.hex}").performClick()
        waitForIdle()

        // Saved: what the volume has now, under the name typed, by Enter.
        onNode(typedInto(MATERIAL_SAVE_NAME)).performTextInput("Brick")
        onNode(typedInto(MATERIAL_SAVE_NAME)).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(listOf("Gold", "Brick"), workspace.materials.saved.map { it.name })
        assertEquals(Colour(200, 30, 40), workspace.materials.saved[1].material.base)
        onAllNodesWithTag("$MATERIAL_SAVED:Brick").assertCountEquals(1)

        // Renamed from its menu.
        onNodeWithTag("$MATERIAL_SAVED:Brick").performMouseInput { rightClick() }
        waitForIdle()
        onNodeWithText("Rename").performClick()
        waitForIdle()
        onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("$MATERIAL_SAVED:Brick"))).performTextClearance()
        onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("$MATERIAL_SAVED:Brick"))).performTextInput("Clay")
        onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("$MATERIAL_SAVED:Brick"))).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(listOf("Gold", "Clay"), workspace.materials.saved.map { it.name })

        // Deleted from its menu; the volume keeps what it took.
        onNodeWithTag("$MATERIAL_SAVED:Gold").performMouseInput { rightClick() }
        waitForIdle()
        onNodeWithText(DELETE_TITLE).performClick()
        waitForIdle()
        assertEquals(listOf("Clay"), workspace.materials.saved.map { it.name })
        onAllNodesWithTag("$MATERIAL_SAVED:Gold").assertCountEquals(0)
    }

    @Test
    fun theLibraryIsKeptBetweenRuns() {
        val folder = Files.createTempDirectory("materials")
        try {
            val file = folder.resolve("preferences.properties")
            val first = MaterialLibrary(FilePreferences(file))
            assertTrue(first.save("Gold", gold))
            assertTrue(first.save("Glass", Material(Colour(240, 250, 255), opacity = 0.2)))
            assertTrue(first.rename("Glass", "Window"))
            first.delete("Nothing")
            val next = MaterialLibrary(FilePreferences(file))
            assertEquals(first.saved, next.saved, "read back as written")
            assertEquals(listOf("Gold", "Window"), next.saved.map { it.name })
        } finally {
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun namesAreKeptApartAndKeysFollowARename() {
        val library = MaterialLibrary(RunPreferences())
        assertFalse(library.save("  ", gold), "a blank name")
        assertTrue(library.save(" Gold ", gold))
        assertTrue(library.save("Gold", Material(red)), "saving under a name replaces it")
        assertEquals(listOf(SavedMaterial("Gold", Material(red), 1)), library.saved)
        assertTrue(library.save("Brick", gold))
        assertFalse(library.rename("Brick", "Gold"), "another has that name")
        assertTrue(library.rename("Brick", "Brick"), "its own name")
        assertTrue(library.rename("Brick", "Clay"))
        assertEquals(listOf(MaterialLibrary.commandOf(1), MaterialLibrary.commandOf(2)), library.commands.map { it.id })
        assertEquals("Material: Clay", library.commands[1].title, "its command keeps its id and takes the new name")
        library.delete("Gold")
        assertTrue(library.save("Steel", gold))
        assertEquals(3, library.saved.last().key, "a key is never given twice")
    }

    @Test
    fun aHundredMaterialsScrollAndAFilterFindsOne() = uiTest {
        val session = session(1)
        val workspace = Workspace(session)
        (1..100).forEach { workspace.materials.save("Material $it", Material(Colour(it, 255 - it, 90))) }
        assertEquals(100, workspace.materials.saved.size, "no limit")
        assertEquals(100, workspace.commands.count { it.id.startsWith("material.saved.") }, "each has its command")
        session.view.select(Selection.Body(BodyId.of(session.part.features.single().id)))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onNodeWithContentDescription("Material ${red.hex}").performClick()
        waitForIdle()
        val list = onNodeWithTag(MATERIAL_LIST).getBoundsInRoot()
        assertTrue((list.bottom - list.top) < 300.dp, "the list is held to a few rows: ${(list.bottom - list.top)}")
        onNodeWithTag("$MATERIAL_SAVED:Material 100").performScrollTo().performClick()
        waitForIdle()
        assertEquals(listOf<Material?>(Material(Colour(100, 155, 90))), session.materials(), "scrolled to and picked")
        onNode(typedInto(MATERIAL_FILTER)).performTextInput("terial 4")
        waitForIdle()
        // Material 4 and 40 to 49.
        onAllNodesWithTag("$MATERIAL_SAVED:Material 4").assertCountEquals(1)
        onAllNodesWithTag("$MATERIAL_SAVED:Material 3").assertCountEquals(0)
        assertTrue(onAllNodes(savedRows).fetchSemanticsNodes().size == 11)
        onAllNodesWithTag("$MATERIAL_SAVED:Material 49").assertCountEquals(1)
        onNode(typedInto(MATERIAL_FILTER)).performTextClearance()
        onNode(typedInto(MATERIAL_FILTER)).performTextInput("material 77")
        onNode(typedInto(MATERIAL_FILTER)).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(listOf<Material?>(Material(Colour(77, 178, 90))), session.materials(), "Enter puts on the one found")
    }

    @Test
    fun aSavedMaterialGoesOnEveryVolumePickedInOneEdit() {
        val session = session(2)
        val workspace = Workspace(session)
        workspace.materials.save("Gold", gold)
        val bodies = session.part.features.map { BodyId.of(it.id) }
        session.view.select(Selection.Rows(bodies.map(Selection::Body)))
        val command = workspace.commands.first { it.id == MaterialLibrary.commandOf(1) }
        assertTrue(command.available(workspace))
        assertEquals("Material: Gold", command.title)
        command.run(workspace)
        assertEquals(listOf<Material?>(gold, gold), session.materials())
        session.undo()
        assertEquals(listOf<Material?>(null, null), session.materials(), "one undo takes both back")
        workspace.materials.delete("Gold")
        assertTrue(workspace.commands.none { it.id == MaterialLibrary.commandOf(1) }, "deleted, its command goes")
    }
}
