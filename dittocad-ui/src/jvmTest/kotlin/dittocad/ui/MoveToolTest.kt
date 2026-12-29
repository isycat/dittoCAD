package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import dittocad.code.units.Dimension
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Vertex
import dittocad.model.document.BodyId
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.viewport.Annotation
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
 * The move tool (owner, 2026-11-16, 2026-11-18): M, R or S opens it on what is picked; its handle's drags, a value
 * typed and point to point all set one location and one rotation, shown as they go, never the origin, which Set origin
 * alone sets; Enter or Apply makes it one edit, Escape takes it all back; Space switches between the arrows, the rings
 * and the scale.
 */
@OptIn(ExperimentalTestApi::class)
class MoveToolTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)
    private val plate = BodyId("F1")

    private fun boundsOf(body: BodyId) = sample.evaluation.bodies.getValue(body).bounds

    private fun plateFeature(): Feature = sample.part.feature(plate.creator)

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
        assertEquals(listOf<Mover>(Mover.Volume(plate.creator)), tool.movers)
        val middle = boundsOf(plate).let { (it.min + it.max) * 0.5 }
        assertNear(middle, handles().map { it.at }.distinct().single(), "its arrows stand at the plate's middle")
        assertEquals(HandleName.LOCATION, handles().map { it.name })
    }

    @Test
    fun dragsAndTypedValuesSetOneLocationWhichEnterMakesOneEdit() = uiTest {
        val before = boundsOf(plate)
        val steps = sample.undoSteps
        val features = sample.part.features.map { it.id }
        sample.view.select(Selection.Body(plate))
        sample.openMove(ToolHandle.MOVE)
        setContent { DittoScreen(workspace) }
        dragRight(HandleName.LOCATION[0])
        val x = boundsOf(plate).minX - before.minX
        assertTrue(x > 0.0, "dragged to the right, it moves along X: $x")
        dragRight(HandleName.LOCATION[0])
        val further = boundsOf(plate).minX - before.minX
        assertTrue(further > x, "a second drag sets the same location: $x, then $further")
        assertEquals(features, sample.part.features.map { it.id }, "nothing added, however many drags")
        val mover = Mover.Volume(plate.creator)
        val y = plateFeature().location[1]
        sample.dragTo(null, listOf(Change(Target.Location(mover, 1), "($y) + 5 mm")))
        assertNear(before.min + Vec3(further, 5.0, 0.0), boundsOf(plate).min, "shown as it goes")
        assertEquals(steps, sample.undoSteps, "nothing is an edit until it is applied")
        assertTrue(workspace.runKeys("Enter"))
        assertNull(sample.view.tool)
        assertEquals(steps.size + 1, sample.undoSteps.size, "applied, it is one edit")
        sample.undo()
        assertEquals(before, boundsOf(plate), "one undo takes all of it back")
        assertFalse(sample.part.feature(plate.creator).moved)
    }

    @Test
    fun escapeTakesBackAllTheToolDid() {
        val before = sample.document
        sample.view.select(Selection.Body(plate))
        sample.openMove(ToolHandle.MOVE)
        sample.dragTo(null, listOf(Change(Target.Location(Mover.Volume(plate.creator), 2), "12 mm")))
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
        assertEquals(before, sample.document, "the origin it stood its handle on is no edit")
    }

    /**
     * A ring tapped opens an angle to type, never a length: written in
     * degrees, a bare number read as degrees, and every ring of the tool sets an angle.
     */
    @Test
    fun aTappedRingTakesAnAngleInDegrees() {
        sample.view.select(Selection.Body(plate))
        assertTrue(workspace.runKeys("R"))
        assertTrue(handles().all { it.dimension == Dimension.ANGLE }, "every ring sets an angle")
        val shown = assertNotNull(handlesShown(sample))
        sample.view.editingSize = tapKeyOf(handles().first { it.name == HandleName.TURN[0] })
        val (size, set) = assertNotNull(tappedSize(sample, shown, emptyList()), "the tapped ring opens its angle")
        assertEquals(Dimension.ANGLE, size.dimension)
        assertEquals(startingAngle(0.0), size.expression, "written as an angle")
        val note = (size.annotation as Annotation.Note).text
        assertEquals(Dimension.ANGLE, quantityOf(note, emptyMap(), Dimension.ANGLE)?.dimension, "shown as an angle: $note")
        set(definitionOf("90", size.dimension))
        val turned = boundsOf(plate)
        assertEquals(20.0, turned.maxY - turned.minY, 1e-6, "90 typed turns it a quarter about X")
        assertEquals(40.0, turned.maxZ - turned.minZ, 1e-6)
    }

    /**
     * Several rotations compose. Each ring rotates about what moves' own axis from where
     * it stands, and every rotation composes into its one rotation, three angles.
     */
    @Test
    fun ringsRotateAboutItsOwnAxesAndRotationsCompose() {
        sample.view.select(Selection.Body(plate))
        assertTrue(workspace.runKeys("R"))
        assertEquals(ToolHandle.ROTATE, sample.view.tool?.handle)
        assertEquals(HandleName.TURN, handles().map { it.name })
        assertTrue(handles().all { it.ring })
        turn(HandleName.TURN[0], 90.0)
        // The plate, 70 x 40 x 20, turned a quarter about X through its middle: 20 deep and 40 high.
        val turned = boundsOf(plate)
        assertEquals(20.0, turned.maxY - turned.minY, 1e-6)
        assertEquals(40.0, turned.maxZ - turned.minZ, 1e-6)
        assertEquals(HandleName.TURN, handles().map { it.name }, "all three rings still show, about its own axes as they now lie")
        turn(HandleName.TURN[2], 90.0)
        val twice = boundsOf(plate)
        assertEquals(70.0, twice.maxZ - twice.minZ, 1e-6, "its own Z, after the first turn, lay along the view's Y")
        assertEquals(3, plateFeature().rotation.size, "one rotation, three angles: ${plateFeature().rotation}")
        assertTrue(workspace.runKeys("Space"))
        assertEquals(ToolHandle.MOVE, sample.view.tool?.handle, "Space switches back to the arrows, never to a scale")
        assertTrue(workspace.runKeys("Space"))
        assertEquals(ToolHandle.ROTATE, sample.view.tool?.handle, "then to the rings")
    }

    /** Scale is a tool of its own: the move tool never becomes it, nor it the move tool, by a key, Space or a mode. */
    @Test
    fun scaleIsNeverAModeOfTheMoveTool() {
        sample.view.select(Selection.Body(plate))
        assertTrue(workspace.runKeys("M"))
        val moving = assertNotNull(sample.view.tool)
        assertEquals(listOf(ToolHandle.MOVE, ToolHandle.ROTATE), sample.handlesOf(moving), "the move tool's modes")
        workspace.runKeys("S")
        sample.openMove(ToolHandle.SCALE)
        assertEquals(ToolHandle.MOVE, moving.handle, "moving is not left for scaling")
        assertTrue(handles().none { it.name == HandleName.SCALE }, "no scale handle while moving")
        assertTrue(workspace.runKeys("Escape"))
        sample.view.select(Selection.Body(plate))
        assertTrue(workspace.runKeys("S"))
        val scaling = assertNotNull(sample.view.tool)
        assertEquals(listOf(ToolHandle.SCALE), sample.handlesOf(scaling), "the scale tool has its own mode alone")
        workspace.runKeys("Space")
        workspace.runKeys("M")
        workspace.runKeys("R")
        assertEquals(ToolHandle.SCALE, scaling.handle, "scaling is not left for moving or rotating")
        assertEquals(setOf(HandleName.SCALE), handles().map { it.name }.toSet())
    }

    /** Scale is offered beside one volume in its right-click menu, never on the action bar, and not for what it cannot scale. */
    @Test
    fun scaleIsInTheMenuOfOneVolumeAndNeverOnTheBar() {
        val scale = workspace.commands.first { it.id == MoveCommands.SCALE }
        sample.view.select(Selection.Body(plate))
        assertTrue(scale.inMenu(workspace), "in the right-click menu of a volume")
        assertTrue(!scale.onBar(workspace), "not on the action bar")
        assertTrue(workspace.offers.now(workspace).none { it.second.title == ToolHandle.SCALE.title }, "nor among what the bar offers")
        sample.view.select(Selection.Part(sample.active))
        assertTrue(!scale.inMenu(workspace), "not offered for a part, which it cannot scale")
        workspace.runKeys("S")
        assertNull(sample.view.tool, "and its key opens nothing there")
    }

    private fun turn(name: String, degrees: Double) {
        val ring = handles().single { it.name == name }
        sample.beginGesture()
        sample.dragTo(null, checkNotNull(ring.drag(degrees)))
        sample.endGesture()
    }

    /** The scale handle stands at the volume's origin, inside it, and shows all the same, the handle setting off too. */
    @Test
    fun theScaleHandleShowsInsideTheVolumeItScalesWhateverTheHandleSetting() = uiTest {
        sample.view.select(Selection.Body(plate))
        setContent { DittoScreen(workspace) }
        assertTrue(workspace.runKeys("S"))
        HandleShow.entries.forEach { show ->
            sample.view.handleShow = show
            waitForIdle()
            onNodeWithTag("$DRAG_HANDLE:${HandleName.SCALE}").assertExists("$show: the scale handle is there to drag")
        }
    }

    @Test
    fun sScalesThePickedVolumeAboutItsOriginByItsHandle() {
        val before = boundsOf(plate)
        sample.view.select(Selection.Body(plate))
        assertTrue(workspace.runKeys("S"))
        assertEquals(ToolHandle.SCALE, sample.view.tool?.handle)
        // A shaft along each of its axes and the ball they stand round: any of them scales it evenly.
        assertEquals(listOf(0, 1, 2, ALONG_ITS_NORMAL), handles().map { it.gizmoAxis })
        assertEquals(1, handles().map { it.drag(it.length * 2) }.distinct().size, "every part sets the one scale")
        val handle = handles().first()
        sample.dragTo(plate.creator, checkNotNull(handle.drag(handle.length * 2)))
        assertEquals("2", plateFeature().scale)
        // The plate, 70 x 40 x 20, twice as large every way about its middle, its origin, which stays where it was.
        val grown = boundsOf(plate)
        assertNear((before.min + before.max) * 0.5, (grown.min + grown.max) * 0.5, "its middle stays")
        assertNear((before.max - before.min) * 2.0, grown.max - grown.min, "twice as large")
        assertTrue(workspace.runKeys("Enter"))
        assertNull(sample.view.tool)
        assertEquals("2", plateFeature().scale)
    }

    @Test
    fun setOriginStandsTheHandleThereMovingNothing() {
        sample.view.select(Selection.Body(plate))
        sample.openMove(ToolHandle.MOVE)
        val before = boundsOf(plate)
        sample.originTo(Vec3(70.0, 40.0, 20.0))
        assertEquals(listOf(Vec3(70.0, 40.0, 20.0)), handles().map { it.at }.distinct())
        assertEquals(before, boundsOf(plate))
        sample.applyMove()
        assertEquals(listOf("70 mm", "40 mm", "20 mm"), plateFeature().origin.map { it.trim() }, "kept, as asked for")
    }

    /**
     * R on a face rotates the face. R on a flat face picked
     * alone shows two rings in its plane, through its middle, that tilt it by a turn of the face, never a move of its
     * volume.
     */
    @Test
    fun rOnAFacePickedShowsRingsThatTiltItByATurnOfTheFace() {
        val top = sample.scene.faces.first { it.body == plate.value && it.face.name.value == "F1.top" }
        sample.view.select(Selection.Faces(listOf(top)))
        assertTrue(workspace.runKeys("R"))
        assertNull(sample.view.tool, "the volume does not move")
        val rings = handles()
        assertEquals(2, rings.size)
        assertTrue(rings.all { it.ring && abs(it.direction.z) <= 1e-9 }, "both in the face's plane")
        assertTrue(rings.all { abs(it.at.z - boundsOf(plate).maxZ) <= 1e-9 }, "on the face, never at the origin")
        val count = sample.part.features.size
        sample.beginGesture()
        sample.dragTo(null, checkNotNull(rings.first().drag(10.0)))
        sample.endGesture()
        // Folded into the plate that made the face, no element of its own (report 616).
        assertEquals(count, sample.part.features.size, "no Turn element")
        assertEquals(1, sample.part.feature(plate.creator).faceRotations.size, "one turn of the face, in the plate")
        assertEquals(emptyList(), sample.evaluation.problems)
    }

    /** Set origin edits the thing's own origin. */
    @Test
    fun setOriginIsOnTheRightButtonsMenuAndWaitsForWhereItGoes() {
        sample.view.select(Selection.Body(plate))
        assertTrue(menuGroups(workspace).flatten().any { it.id == MoveCommands.SET_ORIGIN }, "on the menu of what is picked")
        val before = boundsOf(plate)
        assertTrue(workspace.runCommand(MoveCommands.SET_ORIGIN))
        assertEquals(Waiting.ORIGIN, sample.view.tool?.waitingFor)
        sample.originTo(Vec3(10.0, 0.0, 0.0))
        assertEquals(before, boundsOf(plate), "nothing moved")
        assertTrue(workspace.runKeys("Enter"))
        assertEquals(listOf("10 mm", "0 mm", "0 mm"), plateFeature().origin.map { it.trim() })
    }

    /**
     * Point to point after a move keeps one origin. A move, then point to point, then a rotation: its origin as it was,
     * its handle on it, and one location and one rotation that stand it where all three put it.
     */
    @Test
    fun moveThenPointToPointThenRotateKeepsItsOriginAndTheHandleOnIt() {
        sample.view.select(Selection.Body(plate))
        sample.openMove(ToolHandle.MOVE)
        val mover = Mover.Volume(plate.creator)
        sample.dragTo(null, listOf(Change(Target.Location(mover, 0), "100 mm")))
        // As made, its origin was its middle, where its handle stood: the first move writes it, and nothing after changes it.
        val origin = plateFeature().origin
        assertEquals(listOf("35 mm", "20 mm", "10 mm"), origin, "the middle it was made with")
        val tool = checkNotNull(sample.view.tool)
        tool.waitingFor = Waiting.POINTS
        val from = boundsOf(plate).min
        sample.pointPicked(from to Snapped.VERTEX, plate)
        sample.pointPicked(Vec3(0.0, 0.0, 50.0) to Snapped.FACE)
        assertNear(Vec3(0.0, 0.0, 50.0), boundsOf(plate).min, "the first point landed on the second")
        sample.openMove(ToolHandle.ROTATE)
        turn(HandleName.TURN[2], 90.0)
        assertEquals(origin, plateFeature().origin, "its origin as it was")
        assertNear(sample.handleOf(mover), handles().first().at, "the rings stand on its origin")
        sample.applyMove()
        val feature = plateFeature()
        assertEquals(origin, feature.origin, "applied, its origin as it was")
        assertEquals(3, feature.location.size)
        assertEquals(3, feature.rotation.size)
        assertEquals(sample.part.features.size, sample.part.features.map { it.id }.distinct().size)
    }

    @Test
    fun aVolumeMovedBeforeIsMovedAgainByItsOwnLocation() {
        val mover = Mover.Volume(plate.creator)
        sample.view.select(Selection.Body(plate))
        sample.openMove(ToolHandle.MOVE)
        sample.dragTo(null, listOf(Change(Target.Location(mover, 0), "10 mm")))
        sample.applyMove()
        sample.view.select(Selection.Body(plate))
        assertTrue(workspace.runKeys("M"))
        sample.dragTo(null, listOf(Change(Target.Location(mover, 0), "20 mm")))
        sample.applyMove()
        assertEquals("20 mm", plateFeature().location[0])
    }

    @Test
    fun applyingAMoveARotationOrAScaleNeverAddsAnElement() {
        val features = sample.part.features.map { it.id }
        val elements = sample.part.elements
        listOf("M" to HandleName.LOCATION[0], "R" to HandleName.TURN[2], "S" to HandleName.SCALE).forEach { (key, name) ->
            sample.view.select(Selection.Body(plate))
            assertTrue(workspace.runKeys(key))
            val handle = handles().first { it.name == name }
            sample.dragTo(plate.creator, checkNotNull(handle.drag(handle.length + 15.0)))
            assertTrue(workspace.runKeys("Enter"))
            assertEquals(features, sample.part.features.map { it.id }, "$key adds no element")
            assertEquals(elements, sample.part.elements, "$key adds no element")
        }
        assertTrue(plateFeature().moved, "the plate stands where they put it")
    }

    @Test
    fun aRoundFacePickedIsWhatTheMoveRotatesAbout() {
        sample.view.select(Selection.Body(plate))
        sample.openMove(ToolHandle.ROTATE)
        val corner = Pick.OnVertex(VertexKey(sample.scene.faces.first().body, Vertex(Vec3.ZERO), emptySet()))
        assertFalse(sample.turnAbout(corner), "a corner is no line")
        val round = sample.scene.faces.first { it.face.surface is Cylinder }
        assertTrue(sample.turnAbout(Pick.OnFace(round)))
        val ring = handles().single()
        assertEquals(HandleName.TURN_ABOUT_LINE, ring.name)
        assertEquals(1.0, abs(ring.direction.z), 1e-9, "the hole stands upright")
        turn(HandleName.TURN_ABOUT_LINE, 90.0)
        // The plate, 70 x 40, a quarter turned about the upright hole: 40 x 70.
        val turned = boundsOf(plate)
        assertEquals(40.0, turned.maxX - turned.minX, 1e-6)
        assertEquals(70.0, turned.maxY - turned.minY, 1e-6)
        assertEquals(listOf(HandleName.TURN_ABOUT_LINE), handles().map { it.name }, "its ring stays about the hole")
    }

    /** The vertices of the volume [body] as the model draws them, by the faces that meet at each. */
    private fun corners(maker: String) = Pickables(sample.scene).vertices.keys.filter { BodyId(it.body).creator == FeatureId(maker) }

    @Test
    fun twoPointsPickedThenMLandTheFirstOnTheSecond() {
        val from = corners("F1").minBy { it.vertex.position.x + it.vertex.position.y + it.vertex.position.z }
        val to = corners("F2").maxBy { it.vertex.position.x + it.vertex.position.y + it.vertex.position.z }
        val before = boundsOf(plate)
        sample.view.select(Selection.Vertices(listOf(from, to)))
        assertTrue(workspace.runKeys("M"))
        assertEquals(listOf<Mover>(Mover.Volume(plate.creator)), sample.view.tool?.movers, "the first point's volume moves")
        assertNear(to.vertex.position, boundsOf(plate).min, "its corner on the block's")
        assertNear(before.max - before.min, boundsOf(plate).max - boundsOf(plate).min, "only carried")
    }

    /** (2026-11-18): while the tool waits for a
     * click on the model, point to point, its origin or the line it turns about, its handle is neither shown nor
     * picked, and it is back once the wait ends.
     */
    @Test
    fun theHandleIsNotInTheWayWhileTheToolWaitsForAClickOnTheModel() {
        ToolHandle.entries.forEach { handle ->
            sample.view.select(Selection.Body(plate))
            sample.openMove(handle)
            val tool = checkNotNull(sample.view.tool)
            assertTrue(handles().isNotEmpty(), "$handle shows its handle")
            Waiting.entries.forEach { waiting ->
                tool.waitingFor = waiting
                assertTrue(handles().isEmpty(), "$handle waiting for $waiting shows none")
            }
            tool.waitingFor = null
            assertTrue(handles().isNotEmpty(), "$handle shows it again once the wait ends")
            assertTrue(workspace.runKeys("Escape"))
        }
    }

    /**
     * Point to point from a corner of what moves, not its origin, offers a link that holds that corner on where it
     * landed: turned afterwards, what moves is carried so the corner stays there, its origin where it was.
     */
    @Test
    fun pointToPointLinksThePointItMovedFrom() {
        val corner = corners("F2").maxBy { it.vertex.position.x + it.vertex.position.y + it.vertex.position.z }
        val target = corner.vertex.position
        sample.view.select(Selection.Body(plate))
        sample.openMove(ToolHandle.MOVE)
        val from = boundsOf(plate).min
        checkNotNull(sample.view.tool).waitingFor = Waiting.POINTS
        sample.pointPicked(from to Snapped.VERTEX, plate)
        sample.pointPicked(target to Snapped.VERTEX, BodyId(corner.body))
        assertNotNull(sample.linkOffer, "a link is offered from a corner too")
        sample.answerLink(LinkAnswer.YES)
        val mover = Mover.Volume(plate.creator)
        val origin = sample.originOf(mover)
        sample.dragTo(null, listOf(Change(Target.Rotation(mover, 2), "90 deg")))
        val vertices = sample.evaluation.solids.getValue(plate).vertices.map { it.position }
        assertTrue(vertices.any { (it - target).length < 1e-6 }, "the corner stays where it landed: $vertices")
        assertEquals(origin, sample.originOf(mover), "and the origin is as it was")
    }
}
