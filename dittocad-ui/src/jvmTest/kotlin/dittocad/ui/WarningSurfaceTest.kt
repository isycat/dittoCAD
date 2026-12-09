package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Joining
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Where parts overlap, as the owner checked it on the RC buggy (reports 618–620, 622): a warning in the warning colour,
 * never a failure's red; each row of the list as tall as its two lines; the parts picked from it listed as links; and
 * nothing of a part's under the document's heading.
 */
@OptIn(ExperimentalTestApi::class)
class WarningSurfaceTest {
    private val p1 = PartId("P1")
    private val p2 = PartId("P2")
    private val long = "BS 4168 : Part 8 Hexagon socket countersunk and button head screws - Metric series - Metric M3 x 40:2"

    private fun session(): Session {
        val cube = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")
        val document = Document().updatingPart(p1) { it.adding("cube", cube).first }
            .addingPart(long).let { (two, other) -> two.updatingPart(other) { it.adding("cube", cube).first } }
            .let { Joining.placing(it, mapOf(p2 to Transform.translation(Vec3(5.0, 0.0, 0.0)))) }
        return Session(document, "overlapping").also {
            it.view.enterPart(null)
            it.searchCollisions()
        }
    }

    @Test
    fun anOverlapIsDrawnInTheWarningColourNeverTheErrorRed() {
        val session = session()
        session.showCollision(session.collisions().single())
        val drawn = session.collisionBodies()
        assertTrue(drawn.isNotEmpty())
        assertTrue(drawn.all { it.color == WarningColour.toRgb() })
        assertNotEquals(WarningColour, DittoColorScheme.error)
    }

    /**
     * The sign's count is how many warnings its list holds: overlaps no thicker than the threshold, or ignored, are no
     * warnings, so with only those the sign is not shown at all, never a sign that says 0. The half-cube overlap is 2.5 mm
     * thick on average.
     */
    @Test
    fun theSignCountsItsWarningsAndIsNotShownWithNone() = uiTest {
        val session = session()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onNodeWithTag(WARNINGS).assertTextEquals("1")
        session.setOverlapThreshold("2.6 mm")
        session.searchCollisions()
        waitForIdle()
        assertEquals(1, session.thinnerCollisions())
        assertEquals(0, session.warnings().size)
        assertEquals(emptyList(), onAllNodesWithTag(WARNINGS).fetchSemanticsNodes(), "no sign for no warnings")
        session.setOverlapThreshold("0 mm")
        session.ignoreOverlaps(p2, true)
        session.searchCollisions()
        waitForIdle()
        assertTrue(session.colliding?.collisions.orEmpty().isEmpty(), "never looked for")
        assertEquals(emptyList(), onAllNodesWithTag(WARNINGS).fetchSemanticsNodes(), "nor for overlaps ignored alone")
    }

    /** Each row of the warnings list is as tall as its two lines, however long a part's name (report 619). */
    @Test
    fun eachWarningRowIsAsTallAsItsLines() = uiTest {
        val session = session()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onNodeWithTag(WARNINGS).performClick()
        waitForIdle()
        val rows = onAllNodesWithTag(WARNING_ROW, useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(1, rows.size)
        val row = rows.single()
        // Its two lines: the texts that meet the row, the names in the elements panel apart.
        val texts = (
            onAllNodesWithText(long, substring = true, useUnmergedTree = true).fetchSemanticsNodes() +
                onAllNodesWithText("overlap by", substring = true, useUnmergedTree = true).fetchSemanticsNodes()
            ).filter { it.boundsInRoot.overlaps(row.boundsInRoot) }
        assertEquals(2, texts.size, "its two lines")
        texts.forEach { text ->
            assertTrue(
                text.boundsInRoot.top >= row.boundsInRoot.top && text.boundsInRoot.bottom <= row.boundsInRoot.bottom,
                "within its row",
            )
        }
    }

    /** Parts picked from a warning are listed as links, each picking its part, and called parts (report 620). */
    @Test
    fun partsPickedAreListedAsLinksThatPickThem() = uiTest {
        val session = session()
        session.showCollision(session.collisions().single())
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        assertEquals("2 parts", inspectorTitle(session, session.view.selection))
        val links = onAllNodesWithTag(PICK_LINK)
        assertEquals(2, links.fetchSemanticsNodes().size)
        links[1].performClick()
        waitForIdle()
        assertEquals(Selection.Part(p2), session.view.selection)
    }

    /** How a part moves is a mark beside its name; nothing of the part's stands under the document's heading (report 622). */
    @Test
    fun thePartsFreedomIsAMarkAndTheDocumentsSectionHoldsOnlyItsOwn() = uiTest {
        val session = session()
        session.view.select(Selection.Part(p2))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        assertEquals(1, onAllNodesWithTag(FREEDOM_MARK).fetchSemanticsNodes().size)
        assertEquals(0, onAllNodesWithText("Moves").fetchSemanticsNodes().size)
        val heading = onAllNodesWithText("Document parameters").fetchSemanticsNodes().single().boundsInRoot.top
        assertTrue(
            onAllNodesWithText(SKIP_OVERLAP_CHECK).fetchSemanticsNodes().all {
                it.boundsInRoot.top < heading
            },
            "the part's switch above it",
        )
    }
}
