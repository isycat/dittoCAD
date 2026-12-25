package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression case 289: a snap asks "Create link?", and a link made keeps what was snapped where it was snapped to, moved
 * the way it was snapped, as its target moves: a move handle's arrow, its origin point dragged, a volume's size and a
 * face's press-pull.
 */
@OptIn(ExperimentalTestApi::class)
class SnapLinkTest {
    // The block's height set by a parameter of the part: no number of its script moves its top.
    private val sample = Session(sampleWithRisingBlock().unlocking("thickness", "hole", "rise"), SampleModel.TITLE)
    private val plate = FeatureId("F1")
    private val block = FeatureId("F2")
    private val hole = FeatureId("F3")

    init {
        sample.view.camera = sample.view.camera.turnedTo(StandardView.ISOMETRIC.direction)
    }

    private fun millimetres(written: String) = assertNotNull(evaluateExpression(written, emptyMap()).valueOrNull()).value

    private fun holeOrigin() = (sample.part.feature(hole).definition as ExtrudeFeature).origin.map(::millimetres)

    private fun distanceOf(feature: FeatureId): Double = millimetres(
        when (val definition = sample.part.feature(feature).definition) {
            is ExtrudeFeature -> definition.distance
            is FaceMoveFeature -> definition.distance
            else -> error("no distance")
        },
    )

    /** The plate moved [x] along X. */
    private fun movePlate(x: String) = sample.change(
        sample.part.updating(plate) {
            it.copy(definition = (it.definition as ExtrudeFeature).copy(origin = listOf(x, "0 mm", "0 mm")))
        },
    )

    private fun thickness(written: String) = sample.change(sample.part.withParameter("thickness", written))

    /** A 10 mm square post [height] tall, standing clear of the plate at x = −30 mm. */
    private fun post(height: String): FeatureId {
        sample.add(
            "post",
            ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), height, origin = listOf("-30 mm", "0 mm", "0 mm")),
        )
        return sample.part.features.last().id
    }

    private fun height(feature: FeatureId, written: String) = sample.change(
        sample.part.updating(feature) {
            it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = written))
        },
    )

    /** The plate's depth, as the top of its volume stands. */
    private fun plateDepth(): Double = sample.evaluation.solids.getValue(BodyId(plate.value)).vertices.maxOf { it.position.z }

    /** The flat face of [maker]'s whose outward normal is +Z. */
    private fun topOf(maker: FeatureId): FaceKey = sample.scene.faces.first { face ->
        makerOf(face.face.name) == maker && face.face.surface is Plane &&
            face.face.normalAt(face.face.edges.first().startVertex.position).z > 0.99
    }

    /** Brings [selection]'s handle named [name] to [point], on what [on] says, as a click on the handle and then on it does. */
    private fun reach(selection: Selection, name: String, point: Vec3, on: Snapped) {
        sample.view.select(selection)
        val (feature, handles) = assertNotNull(handlesShown(sample), "$selection has handles")
        val handle = handles.first { it.name == name }
        val length = handle.lengthReaching(point)
        sample.bringTo(Reaching(feature, handle), Reach(point, Offset.Zero, length, on, reachable = handle.canBe(length)))
    }

    private fun ComposeUiTest.view() = onNodeWithContentDescription("model view")

    private fun ComposeUiTest.pixel(point: Vec3): Offset {
        val size = view().fetchSemanticsNode().size
        val at = assertNotNull(sample.view.camera.project(point, size.width, size.height)).pixel
        return Offset(at.x.toFloat(), at.y.toFloat())
    }

    /** Snaps the hole's first arrow to the block's corner in the window, as [anArrowSnappedToACornerAsksAndAlwaysKeepsItThereAndInTheSettings] does. */
    private fun ComposeUiTest.snapTheHoleToTheCorner() {
        sample.view.select(Selection.Feature(hole))
        waitForIdle()
        onNodeWithTag("$DRAG_HANDLE:${HandleName.ORIGIN[0]}").performMouseInput { click(center) }
        waitForIdle()
        val corner = pixel(Vec3(0.0, 0.0, 20.0))
        view().performMouseInput { moveTo(corner) }
        waitForIdle()
        view().performMouseInput { click(corner) }
        waitForIdle()
        onNodeWithTag(LINK_QUESTION).assertExists()
    }

    /** docs/ux-standards.md §4: a heads-up question is answered by its answers' underlined letters, and Escape says No. */
    @Test
    fun theQuestionIsAnsweredByItsLettersAndEscapeSaysNo() = uiTest {
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        snapTheHoleToTheCorner()
        onNodeWithTag(APP_ROOT).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithTag(LINK_QUESTION).assertDoesNotExist()
        assertEquals(emptyList(), sample.document.snapLinks, "Escape answered No")
        sample.undo()
        waitForIdle()
        snapTheHoleToTheCorner()
        onNodeWithTag(APP_ROOT).performKeyInput { pressKey(Key.Y) }
        waitForIdle()
        onNodeWithTag(LINK_QUESTION).assertDoesNotExist()
        assertEquals(1, sample.document.snapLinks.size, "Y answered Yes")
    }

    @Test
    fun everyAnswerHasItsOwnLetterAndEnterGivesTheDefault() {
        val given = mutableListOf<String>()
        val question = Question(
            "Create link?",
            LINK_QUESTION,
            LinkAnswer.entries.map { answer ->
                Answer(answer.marked, escape = answer == LinkAnswer.NO, default = answer == LinkAnswer.YES) { given += answer.label }
            },
        )
        assertEquals(listOf('A', 'Y', 'N', 'V'), question.answers.map { it.letter })
        assertEquals("Never", question.answers.last().label)
        listOf("A", "Y", "N", "V", "Escape", "Enter").forEach { question.answerFor(it)?.give?.invoke() }
        assertEquals(listOf("Always", "Yes", "No", "Never", "No", "Yes"), given)
        assertNull(question.answerFor("Q"), "a letter no answer has answers nothing")
        assertFailsWith<IllegalArgumentException>("two answers may not share a letter") {
            Question("?", "", listOf(Answer("&Yes") {}, Answer("&Yet") {}))
        }
    }

    @Test
    fun anArrowSnappedToACornerAsksAndAlwaysKeepsItThereAndInTheSettings() = uiTest {
        sample.view.select(Selection.Feature(hole))
        val workspace = Workspace(sample)
        setContent { DittoScreen(workspace) }
        onNodeWithTag("$DRAG_HANDLE:${HandleName.ORIGIN[0]}").performMouseInput { click(center) }
        waitForIdle()
        val corner = pixel(Vec3(0.0, 0.0, 20.0))
        view().performMouseInput { moveTo(corner) }
        waitForIdle()
        view().performMouseInput { click(corner) }
        waitForIdle()
        assertEquals(0.0, holeOrigin()[0], "snapped to x = 0")
        onNodeWithTag(LINK_QUESTION).assertExists()
        onNodeWithTag(LinkAnswer.ALWAYS.label).performClick()
        waitForIdle()
        onNodeWithTag(LINK_QUESTION).assertDoesNotExist()
        assertEquals(SnapLinking.ALWAYS, workspace.modelling.linking, "the settings say so from now on")
        // The handle opened the move tool; applied, the move and its link are one edit.
        sample.applyMove()
        val link = sample.document.snapLinks.single()
        assertEquals(HandleOwner.Feature(hole), link.handle.of)
        assertEquals(listOf(HandleName.ORIGIN[0]), link.handle.names, "by the arrow it was snapped with")
        assertIs<Anchor.Corner>(link.to)
        movePlate("-12 mm")
        waitForIdle()
        assertEquals(listOf(-12.0, 20.0, 30.0), holeOrigin(), "X follows the corner; Y and Z stay")
        sample.undo()
        assertEquals(listOf(0.0, 20.0, 30.0), holeOrigin(), "undoing the move takes both back")
        onNodeWithTag(SNAP_LINK_ROW).assertExists()
    }

    @Test
    fun theOriginPointDraggedOntoACornerLinksAtOnceWhenAlwaysIsChosen() = uiTest {
        sample.view.select(Selection.Feature(hole))
        val workspace = Workspace(sample)
        workspace.modelling.choose(SnapLinking.ALWAYS)
        setContent { DittoScreen(workspace) }
        val (from, corner) = pixel(Vec3(70.0, 20.0, 30.0)) to pixel(Vec3(0.0, 0.0, 20.0))
        view().performMouseInput {
            moveTo(from)
            press()
            repeat(8) { step -> moveTo(from + (corner - from) * ((step + 1) / 8f), delayMillis = 16) }
            release()
        }
        waitForIdle()
        onNodeWithTag(LINK_QUESTION).assertDoesNotExist()
        assertEquals(HandleName.ORIGIN, sample.document.snapLinks.single().handle.names, "all three, as it was dragged")
        thickness("25 mm")
        movePlate("4 mm")
        waitForIdle()
        assertEquals(listOf(4.0, 0.0, 25.0), holeOrigin(), "on the corner wherever it goes")
        sample.undo(2)
        sample.undo()
        assertEquals(listOf(70.0, 20.0, 30.0), holeOrigin(), "one undo took back the snap and its link")
        assertEquals(emptyList(), sample.document.snapLinks)
    }

    @Test
    fun aSizeSnappedToAFaceFollowsItAndUnlinkLetsItGo() {
        val post = post("10 mm")
        reach(Selection.Feature(post), HandleName.DISTANCE, Vec3(30.0, 20.0, 20.0), Snapped.FACE)
        assertEquals(20.0, distanceOf(post), "up to the plate's top")
        val link = assertNotNull(sample.linkOffer, "it asks")
        sample.answerLink(LinkAnswer.YES)
        assertIs<Anchor.OnFace>(link.to)
        thickness("26 mm")
        assertEquals(26.0, distanceOf(post), 1e-9, "the post's top stays on the plate's")
        val saved = Session(DocumentFormat.decode(DocumentFormat.encode(sample.document)), "saved")
        assertEquals(sample.document.snapLinks, saved.document.snapLinks, "the link is saved and read back")
        sample.unlinkSnap(sample.document.snapLinks.single())
        thickness("30 mm")
        assertEquals(26.0, distanceOf(post), 1e-9, "unlinked, it stays where it was")
    }

    @Test
    fun aFaceMovedAloneSnappedToAnEdgeFollowsIt() {
        val post = post("30 mm")
        // The block's top, which no feature's size moves: the block's own top moved, up to the post's top edge.
        reach(Selection.Faces(listOf(topOf(block))), HandleName.DISTANCE, Vec3(-25.0, 10.0, 30.0), Snapped.EDGE)
        sample.answerLink(LinkAnswer.YES)
        assertEquals(emptyList(), sample.part.features.filter { it.definition is FaceMoveFeature }, "no element added")
        assertEquals(30.0, blockTop(), 1e-9, "moved up to the post's top")
        assertIs<HandleOwner.Face>(sample.document.snapLinks.single().handle.of, "the block's own top")
        assertIs<Anchor.OnEdge>(sample.document.snapLinks.single().to)
        height(post, "35 mm")
        assertEquals(35.0, blockTop(), 1e-9, "the block's top follows the post's")
    }

    /** How high the block's top stands. */
    private fun blockTop(): Double = topOf(block).face.edges.maxOf { it.startVertex.position.z }

    @Test
    fun aFaceItsMakerSizesSnappedToAnEdgeLinksThatSize() {
        val post = post("30 mm")
        // The plate's top, notched by the hole, is still the plate's to size (report 281): the link holds its depth.
        reach(Selection.Faces(listOf(topOf(plate))), HandleName.DISTANCE, Vec3(-25.0, 10.0, 30.0), Snapped.EDGE)
        sample.answerLink(LinkAnswer.YES)
        assertEquals(emptyList(), sample.part.features.filter { it.definition is FaceMoveFeature }, "no face move")
        assertEquals(HandleOwner.Feature(plate), sample.document.snapLinks.single().handle.of)
        assertEquals(30.0, plateDepth(), 1e-9, "up to the post's top")
        height(post, "35 mm")
        assertEquals(35.0, plateDepth(), 1e-9, "the plate's top follows the post's")
    }

    @Test
    fun aNumberALinkHoldsSetAnyOtherWayLetsTheLinkGo() {
        // Typed into the feature: the post's height.
        val post = post("10 mm")
        reach(Selection.Feature(post), HandleName.DISTANCE, Vec3(30.0, 20.0, 20.0), Snapped.FACE)
        sample.answerLink(LinkAnswer.YES)
        height(post, "12 mm")
        assertEquals(emptyList(), sample.document.snapLinks, "the typed height lets the link go")
        thickness("26 mm")
        assertEquals(12.0, distanceOf(post), 1e-9, "and stays as typed")
        sample.undo(2)
        assertEquals(1, sample.document.snapLinks.size, "undoing the typing brings the link back")
        // Typed into the parameter that gives a size: the plate's thickness, linked to the post's top.
        sample.unlinkSnap(sample.document.snapLinks.single())
        height(post, "30 mm")
        reach(Selection.Faces(listOf(topOf(plate))), HandleName.DISTANCE, Vec3(-25.0, 10.0, 30.0), Snapped.EDGE)
        sample.answerLink(LinkAnswer.YES)
        sample.change(sample.part.withParameter("hole", "9 mm"))
        assertEquals(1, sample.document.snapLinks.size, "a number it does not hold leaves it")
        thickness("22 mm")
        assertEquals(emptyList(), sample.document.snapLinks, "the typed thickness lets it go")
        height(post, "40 mm")
        assertEquals(22.0, plateDepth(), 1e-9, "and stays as typed")
    }

    /** A link an edit breaks: a link an edit lets go is said, with a way to keep it. */
    @Test
    fun aLinkLetGoIsSaidAndCanBeKept() {
        val post = post("10 mm")
        reach(Selection.Feature(post), HandleName.DISTANCE, Vec3(30.0, 20.0, 20.0), Snapped.FACE)
        sample.answerLink(LinkAnswer.YES)
        val link = sample.document.snapLinks.single()
        height(post, "12 mm")
        assertEquals(emptyList(), sample.document.snapLinks, "the typed height lets the link go")
        val said = sample.failures().single { it.what == "A link was let go" }
        assertTrue(checkNotNull(said.why).contains("no longer follows"), said.why)
        said.fixes.single { it.label == "Keep the link" }.apply()
        assertEquals(listOf(link), sample.document.snapLinks, "kept")
        assertEquals(20.0, distanceOf(post), 1e-9, "and the post's top follows the plate's again")
        assertTrue(sample.failures().none { it.what == "A link was let go" }, "nothing more to say")
    }

    @Test
    fun noAndNeverMakeNoLinkAndNeverStopsAsking() {
        val post = post("10 mm")
        reach(Selection.Feature(post), HandleName.DISTANCE, Vec3(30.0, 20.0, 20.0), Snapped.FACE)
        sample.answerLink(LinkAnswer.NO)
        assertEquals(emptyList(), sample.document.snapLinks)
        reach(Selection.Feature(post), HandleName.DISTANCE, Vec3(10.0, 20.0, 20.0), Snapped.FACE)
        sample.answerLink(LinkAnswer.NEVER)
        assertEquals(SnapLinking.NEVER, sample.snapLinkChoice.linking, "kept for the next snap")
        reach(Selection.Feature(post), HandleName.DISTANCE, Vec3(30.0, 20.0, 20.0), Snapped.FACE)
        assertNull(sample.linkOffer, "it no longer asks")
        assertEquals(emptyList(), sample.document.snapLinks)
    }

    @Test
    fun aSnapOntoWhatReadsWhatItMovesOffersNoLink() {
        // The post's height is held to the plate's top: the post reads the plate.
        val post = post("10 mm")
        reach(Selection.Feature(post), HandleName.DISTANCE, Vec3(30.0, 20.0, 20.0), Snapped.FACE)
        sample.answerLink(LinkAnswer.YES)
        // The plate's top to the post's: a link there would read what reads it (report 315).
        reach(Selection.Faces(listOf(topOf(plate))), HandleName.DISTANCE, Vec3(-25.0, 5.0, 20.0), Snapped.FACE)
        assertNull(sample.linkOffer, "no cycle is offered")
        assertEquals(1, sample.document.snapLinks.size)
    }

    @Test
    fun aSnapOntoWhatItMovesOffersNoLink() {
        val post = post("10 mm")
        // The post's own top corner: a link there would chase itself.
        reach(Selection.Feature(post), HandleName.DISTANCE, Vec3(-30.0, 0.0, 10.0), Snapped.VERTEX)
        assertNull(sample.linkOffer)
        assertTrue(sample.document.snapLinks.isEmpty())
    }
}
