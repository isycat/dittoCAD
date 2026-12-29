package dittocad.ui

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import dittocad.kernel.check.MassProperties
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Cutting
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Keep
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.Side
import dittocad.model.evaluation.pieceId
import dittocad.model.evaluation.pressingOrPulling
import dittocad.viewport.FaceKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A plane made a cutting plane from the window: one element, red, splitting what it crosses into derived pieces listed
 * after it, each named after what it came from (owner reports 245 to 250 and 262).
 */
@OptIn(ExperimentalTestApi::class)
class CuttingPlaneCommandTest {
    private val plane = FeatureId("F2")
    private val behind = pieceId(plane, BodyId("F1"), Side.BEHIND, 1)
    private val inFront = pieceId(plane, BodyId("F1"), Side.IN_FRONT, 1)

    private fun volume(session: Session, body: BodyId) = MassProperties.of(session.evaluation.solids.getValue(body)).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    private fun blockAndPlane(): Session {
        val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "10 mm")
        val plane = ConstructionFeature(Datum.Plane(SketchPlane.YZ, listOf("10 mm", "0 mm", "0 mm")))
        return Session(Part().adding("block", block).first.adding("plane", plane).first, "block")
    }

    @Test
    fun aPickedPlaneBecomesACuttingPlaneItselfAndItsPiecesAreListedAfterIt() = uiTest {
        val session = blockAndPlane()
        val workspace = Workspace(session)
        assertFalse(workspace.available(Commands.CUTTING_PLANE), "not without a plane picked")
        session.view.select(Selection.Feature(plane))
        assertFalse(workspace.available(Commands.PLAIN_PLANE), "a plain plane is plain already")
        assertTrue(workspace.runCommand(Commands.CUTTING_PLANE))
        assertEquals(2, session.part.features.size, "one element, the plane itself, not a plane and a cut")
        assertEquals(Cutting(), assertIs<ConstructionFeature>(session.part.feature(plane).definition).cutting)
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(setOf(behind, inFront), session.evaluation.bodies.keys)
        assertNear(10.0 * 20.0 * 10.0, volume(session, behind), "the block behind x = 10")
        assertNear(30.0 * 20.0 * 10.0, volume(session, inFront), "and in front of it")
        assertEquals("block behind", bodyName(session, behind.value))

        setContent { DittoScreen(workspace) }
        onNodeWithText("block in front").assertExists()
        assertEquals(2, onAllNodesWithTag(PIECE_ROW).fetchSemanticsNodes().size, "a row for each piece")
        // The inspector keeps one side: what goes on from here.
        onNodeWithText("In front").performClick()
        waitForIdle()
        assertEquals(Keep.IN_FRONT, (session.part.feature(plane).definition as ConstructionFeature).cutting?.keep)
        assertEquals(setOf(inFront), session.evaluation.bodies.keys)

        session.view.select(Selection.Feature(plane))
        assertTrue(workspace.runCommand(Commands.PLAIN_PLANE))
        assertEquals(setOf(BodyId("F1")), session.evaluation.bodies.keys, "plain again, the block is whole")
    }

    @Test
    fun aCuttingPlaneIsSeenInRedOnlyWhileItIsSelected() {
        val session = blockAndPlane()
        assertTrue(plane in shownDatums(session), "a plain plane is seen")
        session.view.select(Selection.Feature(plane))
        assertTrue(Workspace(session).runCommand(Commands.CUTTING_PLANE))
        assertTrue(plane in shownDatums(session), "selected, the cutting plane is seen")
        val sheet = androidx.compose.ui.graphics.Color(sheetColour(lit = false, colors = darkColorScheme(), cuts = true))
        assertTrue(sheet.red > 0.8f && sheet.green < 0.4f && sheet.blue < 0.4f, "and red: $sheet")
        session.view.select(Selection.Empty)
        assertFalse(plane in shownDatums(session), "not selected, it is not seen, nor picked")
        session.view.select(Selection.Rows(listOf(Selection.Feature(FeatureId("F1")), Selection.Feature(plane))))
        assertTrue(plane in shownDatums(session), "selected among other rows, it is seen")
    }

    @Test
    fun aPieceEditedOnItsOwnIsListedUnderItsPiece() = uiTest {
        val session = blockAndPlane()
        session.view.select(Selection.Feature(plane))
        Workspace(session).runCommand(Commands.CUTTING_PLANE)
        val (pulled, pull) = session.part.pressingOrPulling(FaceName("F1.top"), "5 mm", body = inFront)
        session.change(pulled)
        assertNear(30.0 * 20.0 * 15.0, volume(session, inFront), "the piece in front pulled higher, alone")
        assertNear(10.0 * 20.0 * 10.0, volume(session, behind), "the piece behind as it was")
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        val rows = onAllNodesWithTag(VOLUME_ROW).fetchSemanticsNodes().size + onAllNodesWithTag(PIECE_ROW).fetchSemanticsNodes().size
        assertEquals(5, rows, "block, plane, its two pieces, and the pull under its piece")
        onNodeWithText(session.part.feature(pull).name).assertExists()
    }

    @Test
    fun theRowOfASideThatCameApartSelectsAllItsPiecesAndHidesThemTogether() = uiTest {
        // A base with a post at each end, the plane z = 8 across the posts: two tops come off in front of it.
        val base = ExtrudeFeature(ProfileDefinition.Rectangle("30 mm", "10 mm"), "5 mm")
        fun post(x: String) = ExtrudeFeature(
            ProfileDefinition.Rectangle("5 mm", "10 mm"),
            "10 mm",
            origin = listOf(x, "0 mm", "5 mm"),
            operation = Operation.Add(TargetScope(TargetMode.LISTED, include = listOf(BodyId("F1")))),
        )
        val across = ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "8 mm")), Cutting())
        val part = Part().adding("base", base).first.adding("post", post("0 mm")).first.adding("post 2", post("25 mm")).first
            .adding("across", across).first
        val session = Session(part, "base")
        val tops = (1..2).map { pieceId(FeatureId("F4"), BodyId("F1"), Side.IN_FRONT, it) }
        assertEquals(emptyList(), session.evaluation.problems)
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onNodeWithText("base in front").performClick()
        waitForIdle()
        assertEquals(Selection.Bodies(tops), session.view.selection, "the side's row stands for all its pieces")
        assertEquals(tops.toSet(), session.view.bodiesOf(session.view.selection), "both pieces lit")
        assertEquals("base in front 1, base in front 2", inspectorTitle(session, session.view.selection))
        assertTrue(Workspace(session).runCommand(Commands.HIDE))
        assertTrue(session.view.hidden.containsAll(tops), "hidden together")
        val workspace = Workspace(session)
        fun separate() = (session.part.feature(FeatureId("F4")).definition as ConstructionFeature).cutting?.separate
        fun inFront() = session.evaluation.derived.values.count { it.by == FeatureId("F4") && it.side == Side.IN_FRONT }
        assertEquals(2, inFront(), "two tops in front")
        val behind = Selection.Body(pieceId(FeatureId("F4"), BodyId("F1"), Side.BEHIND, 1))
        session.view.select(behind)
        assertTrue(Commands.KEEP_TOGETHER !in menuGroups(workspace).flatten().map { it.id }, "one piece behind: nothing to keep together")
        session.view.select(Selection.Bodies(tops))
        val offered = menuGroups(workspace).flatten().map { it.id }
        assertTrue(Commands.KEEP_TOGETHER in offered, "the side's row offers to keep its pieces together")
        assertTrue(workspace.runCommand(Commands.KEEP_TOGETHER))
        assertEquals(false, separate(), "the plane keeps each side together")
        assertEquals(1, inFront(), "the tops are one volume now")
        assertTrue(workspace.runCommand(Commands.UNDO))
        assertEquals(true, separate(), "one undo")
    }

    @Test
    fun aVolumeCutInTwoGoesOnAsOnePerPieceUntilItsSwitchPutsItBackTogether() = uiTest {
        val bar = ExtrudeFeature(ProfileDefinition.Rectangle("30 mm", "10 mm"), "10 mm")
        val slot = ExtrudeFeature(
            ProfileDefinition.Rectangle("10 mm", "30 mm"),
            "5 mm",
            origin = listOf("10 mm", "-10 mm", "-1 mm"),
            operation = Operation.Cut(),
            extent = Extent.ThroughAll(Direction.ALONG),
        )
        // A cut a tool makes has its pieces apart (owner, 2026-11-19).
        val session = Session(Part().adding("bar", bar).first.made("slot", slot, null).first, "bar")
        assertTrue(session.part.feature(FeatureId("F2")).apart, "a cut's pieces are volumes of their own from the start")
        val pieces = (1..2).map { pieceId(FeatureId("F2"), BodyId("F1"), null, it) }
        assertEquals(pieces.toSet(), session.evaluation.bodies.keys, "one volume per piece")
        session.view.select(Selection.Feature(FeatureId("F2")))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onNodeWithText("bar 1").assertExists()
        onNodeWithText("bar 2").assertExists()
        // The switch may sit under what floats over the window's foot in the test's small window: its click is asked of it.
        onAllNodes(isToggleable() and hasAnyAncestor(hasTestTag("$SWITCH_FIELD:$SEPARATE_VOLUMES")))[0]
            .performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertFalse(session.part.feature(FeatureId("F2")).apart, "the Separate volumes switch beside the cut's type")
        assertEquals(setOf(BodyId("F1")), session.evaluation.bodies.keys, "the pieces one volume again")
    }

    @Test
    fun aPiecesFacePulledMovesThatPieceAloneAndTheSourcesHeightStillReachesBoth() {
        // The reference example (reports 250, 258): a block cut in half, one half pulled longer, the block made taller.
        val block = ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "10 mm"), "height")
        val across = ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "5 mm")), Cutting())
        val session = Session(Part().withParameter("height", "10 mm").adding("block", block).first.adding("across", across).first, "block")
        val lower = pieceId(FeatureId("F2"), BodyId("F1"), Side.BEHIND, 1)
        val upper = pieceId(FeatureId("F2"), BodyId("F1"), Side.IN_FRONT, 1)
        val top = session.view.shown.faces.single { it.body == upper.value && it.face.name.value == "F1.top" }
        session.view.select(Selection.Faces(listOf(top)))
        val handle = assertNotNull(handlesShown(session)).second.single()
        val term = (handle.moves as Moves.Numbers).terms.single()
        assertEquals(
            Target.FaceMove(top.face.name, upper),
            term.number,
            "the piece's own face, pressed or pulled on it alone, never the block's height",
        )
        session.dragTo(null, listOf(Change(term.number, "5 mm")))
        assertEquals("10 mm", session.part.parameters.single { it.name == "height" }.expression, "the block's height as it was")
        assertNear(20.0 * 10.0 * 10.0, volume(session, upper), "the upper half pulled 5 mm higher")
        assertNear(20.0 * 10.0 * 5.0, volume(session, lower), "the lower half as it was")
        session.change(session.part.withParameter("height", "20 mm"))
        assertNear(20.0 * 10.0 * 20.0, volume(session, upper), "the block made taller reaches the upper half, its pull on top")
        assertNear(20.0 * 10.0 * 5.0, volume(session, lower), "and the lower half, below the plane, as it was")
    }

    @Test
    fun aPickedFaceMakesACuttingPlaneOnItThatSplitsWhatItsPlaneCrosses() {
        val plate = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "10 mm")
        val post = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "30 mm")
        val session = Session(Part().adding("plate", plate).first.adding("post", post).first, "plate")
        val top = session.evaluation.solids.getValue(BodyId("F1")).faces.single { it.name.value == "F1.top" }
        session.view.select(Selection.Faces(listOf(FaceKey("F1", top))))
        assertTrue(Workspace(session).runCommand(Commands.CUT_WITH_FACE))
        val made = session.part.features.last()
        assertEquals(Cutting(), assertIs<ConstructionFeature>(made.definition).cutting)
        assertEquals(Selection.Feature(made.id), session.view.selection)
        assertEquals(emptyList(), session.evaluation.problems)
        assertTrue(BodyId("F1") in session.evaluation.bodies, "the plate, which the plane only touches, stays whole")
        val low = pieceId(made.id, BodyId("F2"), Side.BEHIND, 1)
        val high = pieceId(made.id, BodyId("F2"), Side.IN_FRONT, 1)
        assertNear(10.0 * 10.0 * 10.0, volume(session, low), "the post up to the plate's top")
        assertNear(10.0 * 10.0 * 20.0, volume(session, high), "the post above it")
    }
}
