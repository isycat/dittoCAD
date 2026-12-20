package dittocad.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performMultiModalInput
import androidx.compose.ui.unit.dp
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Cutting
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.PartId
import dittocad.model.document.SketchPlane
import dittocad.model.document.sphere
import dittocad.model.evaluation.Member
import dittocad.model.evaluation.addingAssembly
import dittocad.model.evaluation.levelOf
import dittocad.model.evaluation.membersOf
import dittocad.model.evaluation.movingPart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every row of the elements panel goes through one path, whatever it stands for (reports 577, 578): its lead and fold
 * arrow, its icon, picking, carrying, renaming, hiding and its menu. Same look, same kind: so rows of one
 * level stand alike, each level one step in; every part and assembly folds; no icon ever stands where a fold arrow
 * goes; and every kind of row can be picked, carried and its menu opened the same way.
 */
@OptIn(ExperimentalTestApi::class)
class TreeRowsTest {
    // The bracket being edited, its boss element, its volumes and a cut by a plane's pieces; beside it at the
    // document's level the spring, a part of one solid as a file makes it, and an assembly holding a part.
    private fun session(): Session {
        val bracket = BracketModel.document().copy(name = "bracket")
        val (withSub, sub) = Document.of(bracket).addingAssembly("Blocage vertical")
        val (withHeld, held) = withSub.addingPart("Held")
        val (withSpring, spring) = withHeld.movingPart(held, sub).addingPart("41 - Ressort")
        val document = withSpring.updatingPart(spring) { it.adding("Ressort", sphere("10 mm")).first }
        return Session(document, BracketModel.TITLE).apply {
            // Through the plate, so it leaves two pieces.
            add("slice", ConstructionFeature(Datum.Plane(SketchPlane.YZ, listOf("15 mm", "0 mm", "0 mm")), cutting = Cutting()))
            view.enterPart(PartId("P1"))
        }
    }

    // A row by its name, whether its words are merged into it or found in it.
    private fun row(tag: String, name: String): SemanticsMatcher = hasTestTag(tag) and (hasText(name) or hasAnyDescendant(hasText(name)))

    private fun ComposeUiTest.boundsOf(of: SemanticsMatcher, inside: SemanticsMatcher): Rect =
        onNode(of and hasAnyAncestor(inside), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.iconX(inside: SemanticsMatcher) = boundsOf(hasTestTag(ROW_KIND_ICON), inside).left

    private val tags = listOf(PART_ROW, ASSEMBLY_ROW, ELEMENT_ROW, VOLUME_ROW, PIECE_ROW)

    @Test
    fun rowsOfOneLevelStandAlikeAndEveryRowHasTheSameLead() = uiTest {
        val session = session()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        val top = listOf(row(PART_ROW, "bracket"), row(PART_ROW, "41 - Ressort"), row(ASSEMBLY_ROW, "Blocage vertical"))
        // The reference case: a part beside an assembly, both at the document's level, their icons in one column.
        val topX = top.map { iconX(it) }
        assertEquals(1, topX.distinct().size, "the document's own level in one column: $topX")
        val step = with(density) { 22.dp.toPx() }
        // One level in: the bracket's own rows, and the part the assembly holds.
        val inner = listOf(row(VOLUME_ROW, "plate"), row(ELEMENT_ROW, "boss"), row(VOLUME_ROW, "slots"), row(PART_ROW, "Held"))
        inner.forEach { assertEquals(topX.first() + step, iconX(it), 0.5f, "one step in: $it") }
        // Every row of every kind: its lead, then its icon after it, never in the room the fold arrow takes.
        tags.forEach { tag ->
            val rows = onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
            assertTrue(rows.isNotEmpty(), "a row of $tag")
            rows.forEach { node ->
                val lead = node.children.first { it.config.getOrElseNullable(SemanticsProperties.TestTag) { null } == ROW_LEAD }
                val icon = node.children.first { it.config.getOrElseNullable(SemanticsProperties.TestTag) { null } == ROW_KIND_ICON }
                assertTrue(icon.boundsInRoot.left >= lead.boundsInRoot.right - 0.5f, "$tag: its icon after its lead")
            }
        }
        // Every part and assembly folds, and so does every row holding rows; a row holding none has no arrow.
        (top + row(PART_ROW, "Held") + row(ELEMENT_ROW, "boss")).forEach {
            onNode(hasTestTag(ROW_FOLD) and hasAnyAncestor(it), useUnmergedTree = true).assertExists()
        }
        listOf(row(VOLUME_ROW, "plate"), row(VOLUME_ROW, "slots")).forEach {
            onNode(hasTestTag(ROW_FOLD) and hasAnyAncestor(it), useUnmergedTree = true).assertDoesNotExist()
        }
        // Every row that names something renames it in place, and every row that shows something hides it.
        val named = mapOf(
            row(PART_ROW, "41 - Ressort") to session.document.parts.single { it.name == "41 - Ressort" }.let { Selection.Part(it.id) },
            row(ASSEMBLY_ROW, "Blocage vertical") to Selection.Assembly(session.document.assemblies.single().id),
            row(ELEMENT_ROW, "boss") to Selection.Element(ElementId("E1")),
            row(VOLUME_ROW, "plate") to Selection.Feature(FeatureId("F1")),
        )
        named.forEach { (matcher, stands) ->
            onNode(hasContentDescription("Hide") and hasAnyAncestor(matcher), useUnmergedTree = true).assertExists()
            session.view.renaming = stands
            waitForIdle()
            assertEquals(
                1,
                onAllNodes(hasTestTag(ROW_RENAME), useUnmergedTree = true).fetchSemanticsNodes().size,
                "$stands renamed in place",
            )
            session.view.renaming = null
            waitForIdle()
        }
        onAllNodes(hasContentDescription("Hide") and hasAnyAncestor(hasTestTag(PIECE_ROW)), useUnmergedTree = true).fetchSemanticsNodes()
            .let { assertTrue(it.isNotEmpty(), "a piece hides") }
        // The cut's pieces stand under it, and the cut folds them.
        onNode(hasTestTag(ROW_FOLD) and hasAnyAncestor(row(VOLUME_ROW, "slice")), useUnmergedTree = true).assertExists()
    }

    @Test
    fun aListOfWhichNothingFoldsStartsAtItsEdgeAndEachLevelIsOneStepIn() {
        assertEquals(0.dp, leadOf(0, gutter = false), "no room for arrows where nothing folds")
        assertEquals(22.dp, leadOf(0, gutter = true))
        assertEquals(leadOf(1, gutter = false) + 22.dp, leadOf(2, gutter = false))
        assertEquals(leadOf(1, gutter = true) + 22.dp, leadOf(2, gutter = true))
    }

    @Test
    fun everyKindOfRowIsPickedTogglesAndOpensItsMenuAlike() = uiTest {
        val session = session()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        val spring = Selection.Part(session.document.parts.single { it.name == "41 - Ressort" }.id)
        val sub = Selection.Assembly(session.document.assemblies.single().id)
        onNode(row(PART_ROW, "41 - Ressort")).performClick()
        waitForIdle()
        assertEquals(spring, session.view.selection)
        // Ctrl held: the assembly joins the part, as rows of one part join each other.
        onNode(row(ASSEMBLY_ROW, "Blocage vertical")).performMultiModalInput {
            key { keyDown(Key.CtrlLeft) }
            mouse { click() }
            key { keyUp(Key.CtrlLeft) }
        }
        waitForIdle()
        assertEquals(Selection.Rows(listOf(spring, sub)), session.view.selection, "parts and assemblies are picked together")
        // A row of a part's own and one of the document's are never picked together.
        assertEquals(Selection.Feature(FeatureId("F1")), toggledRow(spring, Selection.Feature(FeatureId("F1"))))
        // The right button picks the row and opens its menu, whatever the row.
        tags.forEach { tag ->
            val node = onAllNodes(hasTestTag(tag))[0]
            node.performMouseInput {
                press(MouseButton.Secondary)
                release(MouseButton.Secondary)
            }
            waitForIdle()
            assertTrue(session.view.selection != Selection.Empty, "$tag: picked by the right button")
        }
    }

    @Test
    fun partsAndAssembliesAreCarriedToReorderAndNestLikeEveryOtherRow() = uiTest {
        val session = session()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        val spring = Member.OfPart(session.document.parts.single { it.name == "41 - Ressort" }.id)
        val sub = session.document.assemblies.single().id
        // The spring carried onto the middle of the assembly's row goes into it.
        carry(row(PART_ROW, "41 - Ressort"), row(ASSEMBLY_ROW, "Blocage vertical"), 0.5f)
        assertEquals(sub, session.document.levelOf(spring), "into the assembly")
        // The assembly carried to the top half of the bracket's row goes before it, at the document's level.
        carry(row(ASSEMBLY_ROW, "Blocage vertical"), row(PART_ROW, "bracket"), 0.1f)
        assertEquals(Member.OfAssembly(sub), session.document.membersOf(null).first(), "before the bracket")
        // Undone, it stands where it stood.
        session.undo()
        assertEquals(Member.OfPart(PartId("P1")), session.document.membersOf(null).first())
    }

    @Test
    fun aPieceCarriedSaysWhyItStaysWhereTheCutMadeIt() = uiTest {
        val session = session()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        val before = session.document
        val piece = onAllNodes(hasTestTag(PIECE_ROW))[0]
        val from = piece.fetchSemanticsNode().boundsInRoot
        val to = onNode(row(VOLUME_ROW, "plate")).fetchSemanticsNode().boundsInRoot
        piece.performMouseInput {
            moveTo(center)
            press()
            repeat(STEPS) { moveBy(Offset(0f, (to.center.y - from.center.y) / STEPS)) }
        }
        waitForIdle()
        onNode(hasTestTag(ROW_HELD) and hasText(PIECE_HELD), useUnmergedTree = true).assertExists()
        piece.performMouseInput { release() }
        waitForIdle()
        assertEquals(before, session.document, "nothing changed")
    }

    @Test
    fun foldsStayAsTheyWereWhenThePanelIsHiddenAndShownAgain() = uiTest {
        val session = session()
        var shown by mutableStateOf(true)
        setContent { MaterialTheme { if (shown) ElementsContent(session) } }
        waitForIdle()
        onNode(hasContentDescription("Unfold") and hasAnyAncestor(row(ELEMENT_ROW, "boss")), useUnmergedTree = true).performClick()
        onNode(
            hasContentDescription("Fold") and hasAnyAncestor(row(ASSEMBLY_ROW, "Blocage vertical")),
            useUnmergedTree = true,
        ).performClick()
        waitForIdle()
        onNode(row(VOLUME_ROW, "disc")).assertExists()
        onNode(row(PART_ROW, "Held")).assertDoesNotExist()
        shown = false
        waitForIdle()
        shown = true
        waitForIdle()
        onNode(row(VOLUME_ROW, "disc")).assertExists()
        onNode(row(PART_ROW, "Held")).assertDoesNotExist()
        assertEquals(true, session.view.folds.opened[ElementId("E1")])
    }

    @Test
    fun aPartsArrowOpensItAndItsSolidHasARowOfItsOwn() = uiTest {
        val session = session()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onNode(hasTestTag(ROW_FOLD) and hasAnyAncestor(row(PART_ROW, "41 - Ressort")), useUnmergedTree = true).performClick()
        waitForIdle()
        // A part of one solid keeps both rows: the part's and its solid's.
        onNode(row(PART_ROW, "41 - Ressort")).assertExists()
        onNode(row(VOLUME_ROW, "Ressort")).assertExists()
        assertEquals(iconX(row(PART_ROW, "41 - Ressort")) + with(density) { 22.dp.toPx() }, iconX(row(VOLUME_ROW, "Ressort")), 0.5f)
    }

    @Test
    fun foldingAnyRowChangesNothingElse() = uiTest {
        val session = session()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        session.view.select(Selection.Feature(FeatureId("F1")))
        waitForIdle()
        val view = session.view
        fun state() = listOf(session.active, view.inPart, view.editing, view.selection, view.operation, view.camera)
        val before = state()
        // Every kind of row that folds, opened then folded: the part edited, parts beside it and in an assembly, an
        // assembly, an element, and a cut holding its pieces.
        val folding = listOf(
            row(PART_ROW, "41 - Ressort"),
            row(PART_ROW, "Held"),
            row(ASSEMBLY_ROW, "Blocage vertical"),
            row(ELEMENT_ROW, "boss"),
            row(VOLUME_ROW, "slice"),
            row(PART_ROW, "bracket"),
        )
        folding.forEach { matcher ->
            repeat(2) {
                onNode(hasTestTag(ROW_FOLD) and hasAnyAncestor(matcher), useUnmergedTree = true).performClick()
                mainClock.advanceTimeBy(SPACED)
                waitForIdle()
                assertEquals(before, state(), "folding $matcher")
            }
        }
        // A part not being edited lists its rows read only under it, and a click on one opens the part and picks it.
        onNode(hasTestTag(ROW_FOLD) and hasAnyAncestor(row(PART_ROW, "41 - Ressort")), useUnmergedTree = true).performClick()
        waitForIdle()
        assertEquals(before, state())
        onNode(row(VOLUME_ROW, "Ressort")).performClick()
        waitForIdle()
        val spring = session.document.parts.single { it.name == "41 - Ressort" }
        assertEquals(spring.id, session.active)
        assertEquals(Selection.Feature(spring.features.single().id), view.selection)
    }

    @Test
    fun aClickSoonAfterAFoldArrowPicksTheRowWithoutOpeningIt() = uiTest {
        val session = session()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        val boss = row(ELEMENT_ROW, "boss")
        onNode(hasTestTag(ROW_FOLD) and hasAnyAncestor(boss), useUnmergedTree = true).performClick()
        onNode(boss).performClick()
        waitForIdle()
        assertEquals(null, session.view.editing, "not opened")
        assertEquals(Selection.Element(ElementId("E1")), session.view.selection)
    }

    private companion object {
        const val STEPS = 6

        // Between two clicks that are not one double click.
        const val SPACED = 1000L
    }

    // Presses on [from]'s row and lets go [at] the share of [to]'s row's height down it.
    private fun ComposeUiTest.carry(from: SemanticsMatcher, to: SemanticsMatcher, at: Float) {
        val start = onNode(from).fetchSemanticsNode().boundsInRoot
        val end = onNode(to).fetchSemanticsNode().boundsInRoot
        val by = Offset(end.left + end.width / 2 - start.center.x, end.top + end.height * at - start.center.y)
        onNode(from).performMouseInput {
            moveTo(center)
            press()
            repeat(STEPS) { moveBy(by / STEPS.toFloat()) }
            release()
        }
        waitForIdle()
    }
}
