package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.evaluation.makerOf
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression case 630: a press held on a round face, picked or while something waits for a place, offers its rims and
 * their centres to pick or snap to, and a snap to a centre is linked as the centre, which follows the round; a sketch's
 * circle held offers its centre to a constraint waiting for picks.
 */
@OptIn(ExperimentalTestApi::class)
class RoundPicksTest {
    // The sample with a 6 mm boss 10 mm tall standing on the plate at (20, 20), and a 10 mm square post off to the side, so
    // the size open on it stands clear of the boss.
    private val sample = Session(SampleModel.document(), SampleModel.TITLE).apply {
        view.camera = view.camera.turnedTo(StandardView.ISOMETRIC.direction)
        add(
            "boss",
            ExtrudeFeature(
                ProfileDefinition.Circle("6 mm"),
                "10 mm",
                origin = listOf("20 mm", "20 mm", "20 mm"),
                operation = Operation.Add(),
            ),
        )
    }
    private val boss = sample.part.features.last().id
    private val post = sample.run {
        add("post", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("-60 mm", "0 mm", "0 mm")))
        part.features.last().id
    }

    private fun millimetres(written: String) = assertNotNull(evaluateExpression(written, emptyMap()).valueOrNull()).value

    private fun distanceOf(feature: FeatureId) = millimetres((sample.part.feature(feature).definition as ExtrudeFeature).distance)

    private fun bossSide(): FaceKey = sample.scene.faces.single { it.face.surface is Cylinder && makerOf(it.face.name) == boss }

    private fun rims(): List<dittocad.viewport.EdgeKey> = Pickables(sample.scene).edges.map { it.key }

    // The point of the boss's side facing the viewer, [z] high.
    private fun facingSide(z: Double): Vec3 {
        val toward = sample.view.camera.facing.let { Vec3(-it.x, -it.y, 0.0).normalized() }
        return Vec3(20.0, 20.0, z) + toward * 6.0
    }

    @Test
    fun aRoundFaceListsItsRimsCentresFirstThenItself() {
        val places = sample.roundPlaces(bossSide(), facingSide(28.0), rimsOf(bossSide(), rims()))
        assertEquals(listOf(Snapped.CENTRE, Snapped.EDGE, Snapped.CENTRE, Snapped.EDGE, Snapped.FACE), places.map { it.on })
        assertEquals(Vec3(20.0, 20.0, 30.0), places[0].point, "the top rim, nearest the press, first")
        assertEquals(Vec3(20.0, 20.0, 20.0), places[2].point)
        assertEquals(6.0, (places[1].point - Vec3(20.0, 20.0, 30.0)).length, 1e-9, "the rim's point is on it")
        assertTrue(places[0].name.startsWith("Centre of circle"), places[0].name)
        assertEquals(places.size, places.map { it.name }.distinct().size, "no two rows read the same: ${places.map { it.name }}")
    }

    @Test
    fun aRoundFacePickedListsItsRimsAfterItAndNoneUnpicked() {
        val side = Pick.OnFace(bossSide())
        assertNull(sample.rimsPicked(listOf(side)) { rims() }, "not picked, nothing more is listed")
        sample.view.select(side)
        val (face, listed) = assertNotNull(sample.rimsPicked(listOf(side)) { rims() })
        assertEquals(bossSide(), face)
        assertEquals(2, listed.size)
        assertTrue(listed.all { it.edge.curve is Circle })
    }

    @Test
    fun aHeldPressWaitingForAPlaceSnapsToTheCentreChosenAndTheLinkFollowsTheRound() = uiTest {
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        sample.view.select(Selection.Feature(post))
        val (feature, handles) = assertNotNull(handlesShown(sample))
        val distance = handles.first { it.name == HandleName.DISTANCE }
        sample.view.reaching = Reaching(feature, distance)
        holdClick(facingSide(28.0))
        assertEquals(10.0, distanceOf(post), "letting go of the held press snapped nothing")
        val through = assertNotNull(sample.view.through, "the places on the boss are listed")
        assertEquals(Snapped.CENTRE, through.places.first().on)
        onNodeWithTag("$THROUGH:0").performClick()
        waitForIdle()
        assertEquals(30.0, distanceOf(post), 1e-9, "up to the centre of the boss's top")
        sample.answerLink(LinkAnswer.YES)
        assertIs<Anchor.Centre>(sample.document.snapLinks.single().to)
        sample.change(sample.part.updating(boss) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "15 mm")) })
        assertEquals(35.0, distanceOf(post), 1e-9, "the post's top follows the centre as the boss grows")
        val saved = Session(DocumentFormat.decode(DocumentFormat.encode(sample.document)), "saved")
        assertEquals(sample.document.snapLinks, saved.document.snapLinks, "the link is saved and read back")
    }

    /**
     * Owner, 2026-11-26: a press held on a flat face, waiting for a place, lists everything under it to snap to:
     * letting go snaps nothing, and a row clicked brings the handle there, never picking it instead.
     */
    @Test
    fun aHeldPressWaitingForAPlaceOnAFlatFaceSnapsToTheRowChosen() = uiTest {
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        sample.view.select(Selection.Feature(post))
        val (feature, handles) = assertNotNull(handlesShown(sample))
        val distance = handles.first { it.name == HandleName.DISTANCE }
        sample.view.reaching = Reaching(feature, distance)
        // On the plate's top, 20 mm up, well away from the boss and every edge.
        holdClick(Vec3(55.0, 8.0, 20.0))
        assertEquals(10.0, distanceOf(post), "letting go of the held press snapped nothing")
        assertNotNull(sample.view.reaching, "still waiting for the place chosen")
        val through = assertNotNull(sample.view.through, "what is under the press is listed")
        val top = through.places.indexOfFirst { it.on == Snapped.FACE }
        assertTrue(top >= 0, "the plate's top is offered as a place: ${through.places.map { it.name }}")
        val picked = sample.view.selection
        onNodeWithTag("$THROUGH:$top").performClick()
        waitForIdle()
        assertEquals(20.0, distanceOf(post), 1e-9, "up to the plate's top")
        assertEquals(picked, sample.view.selection, "the row snaps; it picks nothing")
        assertNull(sample.view.through, "the list closes")
    }

    private fun ComposeUiTest.holdClick(point: Vec3) {
        val view = onNodeWithContentDescription("model view")
        val size = view.fetchSemanticsNode().size
        val at = assertNotNull(sample.view.camera.project(point, size.width, size.height)).pixel.let {
            Offset(it.x.toFloat(), it.y.toFloat())
        }
        mainClock.advanceTimeBy(CLICKS_APART)
        view.performMouseInput { moveTo(at) }
        waitForIdle()
        view.performMouseInput { press() }
        mainClock.advanceTimeBy(HELD)
        waitForIdle()
        view.performMouseInput { release() }
        waitForIdle()
    }

    @Test
    fun aSketchCircleHeldOffersItsCentreToAWaitingConstraint() {
        val part = Session(Part(), "bracket")
        val workspace = Workspace(part)
        val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
        val pointer = { SketchPointer(part, FeatureId("F1"), camera, 800 to 600, reach = 8f) }
        fun click(x: Double, y: Double) = pointer().click(
            camera.project(Vec3(x, y, 0.0), 800, 600)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) },
            false,
        )
        part.newSketch()
        workspace.runKeys("L")
        click(10.0, 10.0)
        click(50.0, 20.0)
        workspace.runKeys("Escape")
        workspace.runKeys("Escape")
        workspace.runKeys("C")
        click(80.0, 30.0)
        click(90.0, 30.0)
        val sketch = (part.part.feature(FeatureId("F1")).definition as SketchFeature).sketch
        val circle = sketch.curves.filterIsInstance<SketchCurve.Circle>().single()
        val line = sketch.curves.filterIsInstance<SketchCurve.Line>().single()
        val held = SketchItem.Curve(circle.id)
        assertEquals(emptyList(), part.roundSketchItems(FeatureId("F1"), held), "nothing more offered while nothing waits")
        assertTrue(workspace.runCommand(SketchCommands.constraintCommand(ConstraintKind.COINCIDENT)))
        val items = part.roundSketchItems(FeatureId("F1"), held)
        assertEquals(listOf(held, SketchItem.Point(circle.centre)), items)
        part.chooseInSketch(FeatureId("F1"), items[1], adding = false)
        part.chooseInSketch(FeatureId("F1"), SketchItem.Point(line.end), adding = false)
        val made = (part.part.feature(FeatureId("F1")).definition as SketchFeature).sketch.constraints
        val coincident = assertIs<SketchConstraint.Coincident>(made.single())
        assertEquals(setOf(circle.centre, line.end), setOf(coincident.a, coincident.b))
    }

    private companion object {
        // Longer than any long press.
        const val HELD = 2_000L
    }
}
