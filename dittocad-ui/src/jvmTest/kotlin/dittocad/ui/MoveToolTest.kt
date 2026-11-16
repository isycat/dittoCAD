package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Vertex
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.TurnAxis
import dittocad.model.document.VolumePlacement
import dittocad.viewport.VertexKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The move tool (owner, 2026-11-16): M or R opens it on what is picked, its handle's drags, a value typed and a pivot
 * set all edit one move, shown as it goes; Enter or Apply makes it one edit, Escape takes it all back; Space switches
 * between the arrows and the rings; the move handle of what is placed by its own origin opens it too.
 */
@OptIn(ExperimentalTestApi::class)
class MoveToolTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)
    private val plate = BodyId("F1")
    private val block = FeatureId("F2")

    private fun boundsOf(body: BodyId) = sample.evaluation.bodies.getValue(body).bounds

    private fun move(): VolumePlacement = sample.placementOf(checkNotNull(sample.view.tool)) ?: error("the tool places nothing")

    private fun handles() = handlesShown(sample)?.second.orEmpty()

    private fun assertNear(expected: Vec3, actual: Vec3, message: String) =
        assertTrue(expected.distanceTo(actual) <= 1e-6, "$message: $expected, not $actual")

    /** Drags the handle [name] 60 pixels to the right, in one press. */
    private fun ComposeUiTest.dragRight(name: String) {
        onNodeWithTag("$DRAG_HANDLE:$name").performMouseInput {
            moveTo(center)
            press()
            repeat(6) { moveBy(Offset(10f, 0f), delayMillis = 16) }
            release()
        }
        waitForIdle()
    }

    @Test
    fun mOpensTheToolOnTheVolumePickedWithItsHandleAtItsMiddle() {
        sample.view.select(Selection.Body(plate))
        assertTrue(workspace.runKeys("M"))
        val tool = assertNotNull(sample.view.tool)
        assertEquals(ToolHandle.MOVE, tool.handle)
        assertEquals(listOf(plate), sample.view.tool?.bodies)
        val middle = boundsOf(plate).let { (it.min + it.max) * 0.5 }
        assertEquals(listOf(middle), handles().map { it.at }.distinct(), "its arrows stand at the plate's middle")
        assertEquals(HandleName.CARRY, handles().map { it.name })
    }

    @Test
    fun dragsAndTypedValuesEditOneMoveWhichEnterMakesOneEdit() = uiTest {
        val before = boundsOf(plate)
        val steps = sample.undoSteps
        val features = sample.part.features.map { it.id }
        sample.view.select(Selection.Body(plate))
        sample.openMove(ToolHandle.MOVE)
        setContent { App(workspace) }
        dragRight(HandleName.CARRY[0])
        val x = move().by[0].removeSuffix(" mm").toDouble()
        assertTrue(x > 0.0, "dragged to the right, it carries along X: ${move().by}")
        dragRight(HandleName.CARRY[0])
        val further = move().by[0].removeSuffix(" mm").toDouble()
        assertTrue(further > x, "a second drag edits the same move: $x, then $further")
        assertEquals(features, sample.part.features.map { it.id }, "nothing added, however many drags: where it stands is its own")
        sample.dragTo(sample.view.tool?.placing, listOf(Change(Target.Carry(1), "5 mm")))
        assertEquals(before.min + Vec3(further, 5.0, 0.0), boundsOf(plate).min, "shown as it goes")
        assertEquals(steps, sample.undoSteps, "nothing is an edit until it is applied")
        assertTrue(workspace.runKeys("Enter"))
        assertNull(sample.view.tool)
        assertEquals(steps.size + 1, sample.undoSteps.size, "applied, it is one edit")
        sample.undo()
        assertEquals(before, boundsOf(plate), "one undo takes all of it back")
        assertNull(sample.part.feature(plate.creator).placement)
    }

    @Test
    fun escapeTakesBackAllTheToolDid() {
        val before = sample.document
        sample.view.select(Selection.Body(plate))
        sample.openMove(ToolHandle.MOVE)
        sample.dragTo(sample.view.tool?.placing, listOf(Change(Target.Carry(2), "12 mm")))
        assertTrue(workspace.runKeys("Escape"))
        assertNull(sample.view.tool)
        assertEquals(before, sample.document)
        assertTrue(!sample.canUndo, "nothing to undo")
    }

    @Test
    fun aMoveThatMovesNothingIsNotKept() {
        val before = sample.document
        sample.view.select(Selection.Body(plate))
        sample.openMove(ToolHandle.MOVE)
        sample.applyMove()
        assertEquals(before, sample.document)
    }

    @Test
    fun rShowsRingsAndOnlyTheOneItTurnsAboutOnceItTurns() {
        sample.view.select(Selection.Body(plate))
        assertTrue(workspace.runKeys("R"))
        assertEquals(ToolHandle.ROTATE, sample.view.tool?.handle)
        assertEquals(HandleName.TURN, handles().map { it.name })
        assertTrue(handles().all { it.ring })
        val ring = handles().single { it.name == HandleName.TURN[0] }
        sample.dragTo(sample.view.tool?.placing, checkNotNull(ring.drag(90.0)))
        assertEquals(TurnAxis.Principal(Axis.X, move().pivot), move().about, "the X ring turns about X through the pivot")
        assertEquals("90 deg", move().angle)
        assertEquals(listOf(HandleName.TURN[0]), handles().map { it.name })
        // The plate, 70 x 40 x 20, turned a quarter about X through its middle: 20 deep and 40 high.
        val turned = boundsOf(plate)
        assertEquals(20.0, turned.max.y - turned.min.y, 1e-9)
        assertEquals(40.0, turned.max.z - turned.min.z, 1e-9)
        assertTrue(workspace.runKeys("Space"))
        assertEquals(ToolHandle.SCALE, sample.view.tool?.handle, "Space switches to the scale handle, the move as it was")
        assertTrue(workspace.runKeys("Space"))
        assertEquals(ToolHandle.MOVE, sample.view.tool?.handle, "then to the arrows")
        assertEquals("90 deg", move().angle)
    }

    @Test
    fun sScalesThePickedVolumeAboutItsMiddleByItsHandle() {
        val before = boundsOf(plate)
        sample.view.select(Selection.Body(plate))
        assertTrue(workspace.runKeys("S"))
        assertEquals(ToolHandle.SCALE, sample.view.tool?.handle)
        val handle = handles().single()
        assertEquals(HandleName.SCALE, handle.name)
        sample.dragTo(sample.view.tool?.placing, checkNotNull(handle.drag(handle.length * 2)))
        assertEquals("2", move().scale)
        // The plate, 70 x 40 x 20, twice as large every way about its middle, which stays where it was.
        val grown = boundsOf(plate)
        assertNear((before.min + before.max) * 0.5, (grown.min + grown.max) * 0.5, "its middle stays")
        assertNear((before.max - before.min) * 2.0, grown.max - grown.min, "twice as large")
        assertEquals(2 * handle.length, handles().single().length, 1e-6, "its arrow twice as long")
        assertTrue(workspace.runKeys("Enter"))
        assertNull(sample.view.tool)
        assertEquals("2", sample.part.feature(plate.creator).placement?.scale)
    }

    @Test
    fun aPivotSetStandsTheHandleThereMovingNothing() {
        sample.view.select(Selection.Body(plate))
        sample.openMove(ToolHandle.MOVE)
        val before = boundsOf(plate)
        sample.pivotTo(Vec3(70.0, 40.0, 20.0))
        assertEquals(listOf(Vec3(70.0, 40.0, 20.0)), handles().map { it.at }.distinct())
        assertEquals(before, boundsOf(plate))
        assertEquals(TurnAxis.Principal(Axis.Z, listOf("70 mm", "40 mm", "20 mm")), move().about, "it turns about the pivot")
    }

    @Test
    fun theMoveHandleOfWhatHasItsOwnOriginOpensTheToolAndSetsTheOrigin() = uiTest {
        val steps = sample.undoSteps
        sample.view.select(Selection.Feature(block))
        setContent { App(workspace) }
        dragRight(HandleName.ORIGIN[0])
        val tool = assertNotNull(sample.view.tool, "the drag opened the tool")
        assertNull(tool.placing, "the origin is what it moves")
        val origin = (sample.part.feature(block).definition as CodeFeature).origin
        assertTrue(origin[0].removeSuffix(" mm").toDouble() > 0.0, "the drag set the origin: $origin")
        assertEquals(steps, sample.undoSteps)
        sample.applyMove()
        assertEquals("Move block", sample.undoSteps.first())
    }

    @Test
    fun aVolumeMovedBeforeIsPlacedAnewNeverMovedByAnotherElement() {
        sample.view.select(Selection.Body(plate))
        sample.openMove(ToolHandle.MOVE)
        val id = checkNotNull(sample.view.tool?.placing)
        assertEquals(plate.creator, id, "the plate's own placement")
        sample.dragTo(id, listOf(Change(Target.Carry(0), "10 mm")))
        sample.applyMove()
        sample.view.select(Selection.Body(plate))
        assertTrue(workspace.runKeys("M"))
        assertEquals(id, sample.view.tool?.placing)
        sample.dragTo(id, listOf(Change(Target.Carry(0), "20 mm")))
        sample.applyMove()
        assertEquals("20 mm", sample.part.feature(id).placement?.by?.get(0))
    }

    @Test
    fun applyingAMoveARotationOrAScaleNeverAddsAnElement() {
        val features = sample.part.features.map { it.id }
        val elements = sample.part.elements
        listOf("M" to HandleName.CARRY[0], "R" to HandleName.TURN[2], "S" to HandleName.SCALE).forEach { (key, name) ->
            sample.view.select(Selection.Body(plate))
            assertTrue(workspace.runKeys(key))
            val handle = handles().single { it.name == name }
            sample.dragTo(sample.view.tool?.placing, checkNotNull(handle.drag(handle.length + 15.0)))
            assertTrue(workspace.runKeys("Enter"))
            assertEquals(features, sample.part.features.map { it.id }, "$key adds no element")
            assertEquals(elements, sample.part.elements, "$key adds no element")
        }
        assertNotNull(sample.part.feature(plate.creator).placement, "the plate stands where they put it")
    }

    @Test
    fun aRingClickedOpensItsAngleAndWaitsForALineToRotateAbout() = uiTest {
        sample.view.select(Selection.Body(plate))
        sample.openMove(ToolHandle.ROTATE)
        setContent { App(workspace) }
        onNodeWithTag("$DRAG_HANDLE:${HandleName.TURN[2]}").performMouseInput { click(center) }
        waitForIdle()
        assertEquals(HandleName.TURN[2], sample.view.reaching?.handle?.name, "it waits for a line")
        assertEquals(HandleName.TURN[2], sample.view.editingSize, "its angle is open to type")
    }

    @Test
    fun aRoundFacePickedForARingIsWhatTheMoveRotatesAbout() {
        sample.view.select(Selection.Body(plate))
        sample.openMove(ToolHandle.ROTATE)
        val corner = Pick.OnVertex(VertexKey(sample.scene.faces.first().body, Vertex(Vec3.ZERO), emptySet()))
        assertFalse(sample.turnAbout(corner), "a corner is no line")
        val round = sample.scene.faces.first { it.face.surface is Cylinder }
        assertTrue(sample.turnAbout(Pick.OnFace(round)))
        assertIs<TurnAxis.OfFace>(move().about)
        val ring = handles().single()
        assertEquals(HandleName.TURN_ABOUT_LINE, ring.name)
        assertEquals(1.0, abs(ring.direction.z), 1e-9, "the hole stands upright")
        sample.dragTo(sample.view.tool?.placing, checkNotNull(ring.drag(90.0)))
        assertEquals("90 deg", move().angle)
        // The plate, 70 x 40, a quarter turned about the upright hole: 40 x 70.
        val turned = boundsOf(plate)
        assertEquals(40.0, turned.max.x - turned.min.x, 1e-9)
        assertEquals(70.0, turned.max.y - turned.min.y, 1e-9)
        assertEquals(listOf(HandleName.TURN_ABOUT_LINE), handles().map { it.name }, "its ring stays about the hole")
    }

    /** A circle edge, the hole's rim, turns the move about the hole's axis, as the hole's face does (report 521). */
    @Test
    fun aCircleEdgePickedForARingTurnsAboutItsRoundFacesAxis() {
        sample.view.select(Selection.Body(plate))
        sample.openMove(ToolHandle.ROTATE)
        val rim = Pickables(sample.scene).edges.first { it.key.edge.curve is dittocad.kernel.geometry.Circle }.key
        assertTrue(sample.turnAbout(Pick.OnEdge(rim)))
        val about = assertIs<TurnAxis.OfFace>(move().about)
        assertTrue(
            sample.scene.faces.any {
                it.face.name.value == about.face.value && it.face.surface is Cylinder
            },
            "about the hole's face",
        )
    }

    /** The vertices of the volume [body] as the model draws them, by the faces that meet at each. */
    private fun corners(maker: String) = Pickables(sample.scene).vertices.keys.filter { BodyId(it.body).creator == FeatureId(maker) }

    @Test
    fun twoPointsPickedThenMLandTheFirstOnTheSecondAndOfferALink() {
        val from = corners("F1").minBy { it.vertex.position.x + it.vertex.position.y + it.vertex.position.z }
        val to = corners("F2").maxBy { it.vertex.position.x + it.vertex.position.y + it.vertex.position.z }
        val before = boundsOf(plate)
        sample.view.select(Selection.Vertices(listOf(from, to)))
        assertTrue(workspace.runKeys("M"))
        assertEquals(listOf(plate), sample.view.tool?.bodies, "the first point's volume moves")
        assertEquals(to.vertex.position, boundsOf(plate).min, "its corner on the block's")
        assertEquals(before.max - before.min, boundsOf(plate).max - boundsOf(plate).min, "only carried")
        assertNotNull(sample.linkOffer, "a snap action offers a link")
        assertEquals(listOf(to.vertex.position), handles().map { it.at }.distinct(), "the handle stands on the point it went to")
    }

    @Test
    fun pointToPointInTheToolTakesTwoPlacesAndASetPivotKeepsATurnWhereItIs() {
        sample.view.select(Selection.Body(plate))
        sample.openMove(ToolHandle.ROTATE)
        val ring = handles().single { it.name == HandleName.TURN[2] }
        sample.dragTo(sample.view.tool?.placing, checkNotNull(ring.drag(90.0)))
        val turned = boundsOf(plate)
        sample.pivotTo(Vec3(0.0, 0.0, 0.0))
        assertNear(turned.min, boundsOf(plate).min, "a pivot set moves nothing, turned as it is")
        assertNear(turned.max, boundsOf(plate).max, "a pivot set moves nothing, turned as it is")
        assertEquals(listOf(Vec3.ZERO), handles().map { it.at }.distinct())
        val tool = checkNotNull(sample.view.tool)
        tool.waitingFor = Waiting.POINTS
        sample.pointPicked(turned.min to Snapped.VERTEX)
        assertEquals(turned.min, tool.from, "the point to move")
        sample.pointPicked(Vec3(100.0, 0.0, 0.0) to Snapped.FACE)
        assertFalse(tool.pointing, "two places, and it is done")
        assertNear(Vec3(100.0, 0.0, 0.0), boundsOf(plate).min, "the first place landed on the second")
        assertEquals("90 deg", move().angle, "still turned")
    }

    /**
     * Point to point offers a link to where the first point went only where that point is on what moves.
     */
    @Test
    fun pointToPointOffersALinkOnlyFromAPointOnWhatMoves() {
        val corner = corners("F2").maxBy { it.vertex.position.x + it.vertex.position.y + it.vertex.position.z }
        val (target, other) = corner.vertex.position to BodyId(corner.body)
        mapOf(plate to true, other to false).forEach { (on, offers) ->
            val fresh = MoveToolTest()
            fresh.sample.view.select(Selection.Body(plate))
            fresh.sample.openMove(ToolHandle.MOVE)
            checkNotNull(fresh.sample.view.tool).waitingFor = Waiting.POINTS
            fresh.sample.pointPicked(fresh.boundsOf(on).min to Snapped.VERTEX, on)
            fresh.sample.pointPicked(target to Snapped.VERTEX, other)
            assertEquals(offers, fresh.sample.linkOffer != null, "from a point on $on, a link offered: $offers")
        }
    }
}
