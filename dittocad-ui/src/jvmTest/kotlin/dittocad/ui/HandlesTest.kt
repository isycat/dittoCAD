package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performMultiModalInput
import androidx.compose.ui.test.pressKey
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.makerOf
import dittocad.viewport.Picking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Handles on the model move an extrusion's faces, as one edit; a parameter a size names keeps its link. */
@OptIn(ExperimentalTestApi::class)
class HandlesTest {
    private val sample = Session(SampleModel.document().unlocking("thickness", "hole"), SampleModel.TITLE)
    private val plate = FeatureId("F1")
    private val hole = FeatureId("F3")

    // The handle of the cut's depth that faces the viewer from the starting view: its top, where it starts.
    private val holeDepth = HandleName.START

    private fun handles(feature: FeatureId = plate) = handlesOf(
        sample.part.feature(feature),
        sample.evaluation.parameters.inScope,
        sample.evaluation.sketches,
        sample.view.camera.right,
        facing = sample.view.camera.facing,
    )

    private fun distanceOf(feature: FeatureId) = (sample.part.feature(feature).definition as ExtrudeFeature).distance

    @Test
    fun aFaceHandleOnAFaceTheEyeCannotSeeIsLeftOut() {
        val aim = Aim(sample.view.shown, Picking(sample.view.shown), sample.view.camera, 1600 to 1000, 8f)
        val all = handles()
        val seen = aim.inSight(all, 34f).map { it.name }
        assertTrue(HandleName.DISTANCE in seen, "the plate's top is seen: $seen")
        assertTrue(HandleName.START !in seen, "its underside is hidden by the plate itself: $seen")
        assertTrue(seen.size < all.size)
    }

    @Test
    fun everyFaceOfARectangleExtrusionHasAHandle() {
        val handles = handles()
        assertEquals(
            listOf(
                HandleName.WIDTH,
                HandleName.HEIGHT,
                HandleName.WIDTH_START,
                HandleName.HEIGHT_START,
                HandleName.DISTANCE,
                HandleName.START,
            ),
            handles.map { it.name },
        )
        val distance = handles.single { it.name == HandleName.DISTANCE }
        assertEquals(20.0, distance.at.z, "on the plate's top")
        assertEquals(
            listOf(Change(Target.Parameter("thickness"), "24 mm")),
            distance.drag(24.0),
            "a size a parameter gives drags the parameter",
        )
        assertEquals(listOf(Change(Target.Size(SizeField.WIDTH), "75.5 mm")), handles.first().drag(75.5))
    }

    @Test
    fun theStartMovesTheOriginWithTheSizeSoTheFarSideStaysPut() {
        val start = handles().single { it.name == HandleName.START }
        assertEquals(0.0, start.at.z, "on the plate's underside")
        assertEquals(listOf(Change(Target.Parameter("thickness"), "25 mm"), Change(Target.Origin(2), "-5 mm")), start.drag(25.0))
        val near = handles().single { it.name == HandleName.WIDTH_START }
        assertEquals(listOf(Change(Target.Size(SizeField.WIDTH), "72 mm"), Change(Target.Origin(0), "-2 mm")), near.drag(72.0))
    }

    @Test
    fun aSelectedFaceShowsTheHandleThatMovesIt() {
        val faces = sample.scene.faces.filter { it.body == "F1" }
        val top = faces.first { it.face.name.value.startsWith("F1.top") }
        assertEquals(listOf(HandleName.DISTANCE), handlesMoving(top, handles(), mesh = null).map { it.name })
        val bottom = faces.first { key -> handlesMoving(key, handles(), mesh = null).any { it.name == HandleName.START } }
        assertTrue(abs(bottom.face.surface.signedDistance(Vec3(10.0, 10.0, 0.0))) < 1e-9, "the underside has its handle")
    }

    @Test
    fun aHandleReachesAPointAlongItsArrowOrARadiusOutFromItsAxis() {
        val distance = handles().single { it.name == HandleName.DISTANCE }
        assertEquals(35.0, distance.lengthReaching(Vec3(3.0, 4.0, 35.0)))
        val radius = handles(hole).single { it.name == HandleName.RADIUS }
        assertEquals(12.0, radius.lengthReaching(Vec3(70.0, 32.0, -3.0)), 1e-9)
    }

    @Test
    fun aTargetIsAVertexFirstThenAnEdgeThenThePointOnTheFace() {
        val camera = sample.view.camera
        val size = 1024 to 768
        val aim = Aim(sample.scene, dittocad.viewport.Picking(sample.scene), camera, size, snap = 10f)
        val distance = handles().single { it.name == HandleName.DISTANCE }
        fun pixel(point: Vec3) = camera.project(point, size.first, size.second)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }
        val corner = aim.reachAt(distance, pixel(Vec3(0.0, 0.0, 20.0)) + Offset(3f, 2f))
        assertEquals(Snapped.VERTEX, corner?.on)
        assertTrue(corner!!.point.distanceTo(Vec3(0.0, 0.0, 20.0)) < 1e-9, "on the vertex itself: ${corner.point}")
        val edge = aim.reachAt(distance, pixel(Vec3(20.0, 0.0, 20.0)) + Offset(0f, 3f))
        assertEquals(Snapped.EDGE, edge?.on)
        assertTrue(abs(edge!!.point.z - 20.0) < 1e-6 && abs(edge.point.y) < 1e-6, "on the plate's top front edge: ${edge.point}")
        val face = aim.reachAt(distance, pixel(Vec3(20.0, 20.0, 20.0)))
        assertEquals(Snapped.FACE, face?.on)
        assertEquals(20.0, face!!.length, 1e-6, "the top's own plane is where the distance already reaches")
    }

    @Test
    fun aTargetIsAlsoAStraightEdgesMiddleAndAFlatFacesCentre() {
        val camera = sample.view.camera
        val size = 1024 to 768
        val aim = Aim(sample.scene, dittocad.viewport.Picking(sample.scene), camera, size, snap = 10f)
        val distance = handles().single { it.name == HandleName.DISTANCE }
        fun pixel(point: Vec3) = camera.project(point, size.first, size.second)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }
        val middle = aim.reachAt(distance, pixel(Vec3(35.0, 0.0, 20.0)) + Offset(0f, 3f))
        assertEquals(Snapped.MIDPOINT, middle?.on, "the middle of the plate's top front edge")
        assertTrue(middle!!.point.distanceTo(Vec3(35.0, 0.0, 20.0)) < 1e-9, "${middle.point}")
        // The plate's front, 70 wide and 20 high, has its centre in its middle.
        val front = Vec3(35.0, 0.0, 10.0)
        assertTrue(sample.scene.centres.any { it.second.distanceTo(front) < 1e-9 }, "the front's centre is a place to aim at")
        val centre = aim.reachAt(distance, pixel(front) + Offset(2f, 0f))
        assertEquals(Snapped.CENTRE, centre?.on)
        assertTrue(centre!!.point.distanceTo(front) < 1e-9, "${centre.point}")
    }

    @Test
    fun withCtrlATargetIsAPlaneThroughTheOrigin() {
        val camera = sample.view.camera.turnedTo(StandardView.FRONT.direction)
        val size = 1024 to 768
        val aim = Aim(sample.scene, dittocad.viewport.Picking(sample.scene), camera, size, snap = 10f)
        val distance = handles().single { it.name == HandleName.DISTANCE }
        fun pixel(point: Vec3) = camera.project(point, size.first, size.second)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }
        // From the front, YZ and XY are seen edge-on, as lines; XZ face-on, behind the plate's front.
        val onLine = aim.reachAt(distance, pixel(Vec3(0.0, 0.0, 35.0)) + Offset(4f, 0f), planes = true)
        assertEquals(OriginPlane.YZ, onLine?.plane, "near the YZ plane's line")
        assertEquals(Snapped.PLANE, onLine?.on)
        assertEquals(35.0, onLine!!.length, 1e-3, "the top brought up to the height pointed at on it")
        val over = aim.reachAt(distance, pixel(Vec3(30.0, 0.0, 10.0)), planes = true)
        assertEquals(OriginPlane.XZ, over?.plane, "over the plate, the plane behind it")
        assertEquals(10.0, over!!.length, 1e-3)
        assertEquals(Snapped.FACE, aim.reachAt(distance, pixel(Vec3(30.0, 0.0, 10.0)))?.on, "without Ctrl, the plate's front")
        assertTrue(aim.planesHalf >= 70.0, "the planes reach past the model: ${aim.planesHalf}")
    }

    @Test
    fun holdingCtrlWhileAHandleWaitsShowsThePlanesAndAClickBringsTheFaceToOne() = uiTest {
        sample.view.select(Selection.Feature(plate))
        sample.view.camera = sample.view.camera.turnedTo(StandardView.FRONT.direction)
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$DRAG_HANDLE:${HandleName.DISTANCE}").performMouseInput { click(center) }
        waitForIdle()
        val waiting = assertNotNull(sample.view.reaching, "a plain click on a handle waits for a target")
        val model = onNodeWithContentDescription("model view")
        var at = Offset.Zero
        model.performMultiModalInput {
            at = sample.view.camera.project(Vec3(0.0, 0.0, 35.0), width, height)!!.pixel.let { Offset(it.x.toFloat() + 4f, it.y.toFloat()) }
            key { keyDown(Key.CtrlLeft) }
            mouse { moveTo(at) }
        }
        waitForIdle()
        assertTrue(waiting.planes, "Ctrl shows the planes")
        assertEquals(OriginPlane.YZ, waiting.toward?.plane, "the pointer is by the YZ plane's line")
        model.performMultiModalInput {
            mouse { click(at) }
            key { keyUp(Key.CtrlLeft) }
        }
        waitForIdle()
        assertNull(sample.view.reaching, "the click reached it")
        assertEquals(35.0, handles().single { it.name == HandleName.DISTANCE }.length, 1e-3, "the top is where the plane was pointed at")
    }

    @Test
    fun aDragSnapsToTheZoomsStepsToLargeStepsWithCtrlAndNotAtAllWithShift() {
        assertEquals(0.5, stepFor(millimetresPerPixel = 0.1))
        assertEquals(5.0, stepFor(millimetresPerPixel = 0.1, Snap.LARGE), "large steps are ten times the zoom's")
        assertEquals(0.01, stepFor(millimetresPerPixel = 0.1, Snap.NONE), "no snap is the finest step a size is written to")
        assertEquals(23.5, snapped(23.456, 0.5))
        assertEquals(23.46, snapped(23.456, 0.01), 1e-12)
        assertEquals(0.5, snapped(-3.0, 0.5), "never shorter than a step")
    }

    @Test
    fun draggingTheDistanceShowsItFromThePressAndIsOneEditThatUndoesAtOnce() = uiTest {
        sample.view.select(Selection.Feature(hole))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        val grip = onNodeWithTag("$DRAG_HANDLE:$holeDepth")
        grip.performMouseInput {
            moveTo(center)
            press()
        }
        onNodeWithTag(HEADS_UP).assertExists()
        grip.performMouseInput {
            repeat(6) { moveBy(Offset(0f, 10f), delayMillis = 16) }
            release()
        }
        waitForIdle()
        onNodeWithTag(HEADS_UP).assertDoesNotExist()
        assertTrue(distanceOf(hole) != "-40 mm", "the cut's distance follows the drag: ${distanceOf(hole)}")
        assertTrue(distanceOf(hole).startsWith("-"), "and keeps its sign")
        sample.undo()
        assertEquals("-40 mm", distanceOf(hole), "one undo takes the whole drag back")
    }

    @Test
    fun aDragBroughtBackToThePressIsExactlyWhereItBeganAndTheHeadsUpShowsTheChangeSigned() = uiTest {
        sample.view.select(Selection.Feature(hole))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        val grip = onNodeWithTag("$DRAG_HANDLE:$holeDepth")
        grip.performMouseInput {
            moveTo(center)
            press()
            repeat(5) { moveBy(Offset(0f, 9f), delayMillis = 16) }
        }
        waitForIdle()
        val shown = onAllNodes(hasAnyAncestor(hasTestTag(HEADS_UP))).fetchSemanticsNodes()
            .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
        assertTrue(shown.any { it.startsWith("+") || it.startsWith("−") }, "the change alone, signed: $shown")
        assertTrue(shown.none { it.contains("Distance") }, "no name before it: $shown")
        grip.performMouseInput {
            repeat(5) { moveBy(Offset(0f, -9f), delayMillis = 16) }
            release()
        }
        waitForIdle()
        assertEquals("-40 mm", distanceOf(hole), "back at the press, nothing has moved")
    }

    @Test
    fun twoPickedFlatFacesShowTheDistanceBetweenParallelPlanesOrTheAngleBetweenThem() {
        fun face(name: String) = sample.scene.faces.first { it.body == "F1" && it.face.name.value.startsWith("F1.$name") }
        sample.view.select(Selection.Faces(listOf(face("top"), face("bottom"))))
        // The distance is a size to type into, drawn with the sizes to edit (RelationEditsTest).
        val apart = relationSizes(sample).single().first.annotation
        assertTrue(apart is dittocad.viewport.Annotation.Span, "a distance: $apart")
        assertEquals("20", apart.text)
        sample.view.select(Selection.Faces(listOf(face("top"), face("side0"))))
        val shown = annotationsOf(sample)
        val angle = shown.filterIsInstance<dittocad.viewport.Annotation.Angle>().single()
        assertTrue(angle.text.startsWith("90"), "square: ${angle.text}")
        assertEquals(0.0, angle.from dot angle.to, 1e-9, "an arc from one face round to the other")
        assertTrue(shown.filterIsInstance<dittocad.viewport.Annotation.Span>().size >= 2, "with each face's main sizes: $shown")
    }

    @Test
    fun aSecondDragMovesAsFarAsTheFirstForTheSameTravel() = uiTest {
        val workspace = Workspace(sample)
        // Parallel, so a millimetre is as many pixels wherever the face goes.
        sample.view.camera = sample.view.camera.copy(projection = dittocad.viewport.Projection.ORTHOGRAPHIC)
        sample.view.select(Selection.Feature(hole))
        setContent { DittoScreen(workspace) }
        fun millimetres() = Regex("-?[0-9.]+").find(distanceOf(hole))!!.value.toDouble()
        fun drag() {
            // Along the arrow, a whole number of millimetres as the view shows them now: as far from the half millimetre,
            // where the snap would round the other way, as can be.
            val handle = assertNotNull(handlesShown(sample)).second.single { it.name == holeDepth }
            val size = onNodeWithContentDescription("model view").fetchSemanticsNode().size
            val screen = assertNotNull(onScreen(handle, sample.view.camera, size.width, size.height))
            val step = screen.along * (TRAVEL_MILLIMETRES * screen.pixelsPerMillimetre / TRAVEL_STEPS)
            onNodeWithTag("$DRAG_HANDLE:$holeDepth").performMouseInput {
                moveTo(center)
                press()
                repeat(TRAVEL_STEPS) { moveBy(step, delayMillis = 16) }
                release()
            }
            waitForIdle()
        }
        val before = millimetres()
        drag()
        val first = millimetres() - before
        assertTrue(first != 0.0, "the first drag moves the face")
        drag()
        assertEquals(first, millimetres() - before - first, 1e-9, "the second drag moves it as far again, no more and no less")
    }

    @Test
    fun aPressThatBarelyMovesChangesNothingAndPicksTheHandleForTheNextClick() = uiTest {
        sample.view.select(Selection.Feature(hole))
        val workspace = Workspace(sample)
        setContent { DittoScreen(workspace) }
        onNodeWithTag("$DRAG_HANDLE:$holeDepth").performMouseInput {
            moveTo(center)
            press()
            moveBy(Offset(0f, 2f))
            release()
        }
        waitForIdle()
        assertEquals("-40 mm", distanceOf(hole), "inside the dead zone nothing moves")
        assertEquals(holeDepth, sample.view.reaching?.handle?.name, "a click picks the handle")
        assertEquals(SizeField.DISTANCE.label, sample.view.editingSize, "and opens its size for typing")
        assertTrue(workspace.runKeys("Escape"))
        assertEquals(null, sample.view.reaching, "Escape stops waiting")
    }

    /**
     * A handle clicked on a picked face opens its size to type, as on a picked feature (report 484), and typing it ends
     * the wait for a click on the model (report 490).
     */
    @Test
    fun aHandleClickedOnAPickedFaceOpensItsSizeAndTypingEndsTheWait() = uiTest {
        sample.view.select(sample.scene.faces.first { it.body == "F1" && it.face.name.value == "F1.top" })
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onNodeWithTag("$DRAG_HANDLE:${HandleName.DISTANCE}").performMouseInput {
            moveTo(center)
            press()
            release()
        }
        waitForIdle()
        assertNotNull(sample.view.reaching, "the click waits for the model")
        onNodeWithTag(SIZE_EDITOR).assertExists("and opens the face's distance to type")
        onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(SIZE_EDITOR))).performKeyInput { pressKey(Key.Three) }
        waitForIdle()
        assertNull(sample.view.reaching, "typed, it no longer waits for a click on the model")
    }

    @Test
    fun aRadiusHandlePointsAcrossTheScreenNeverAtTheEye() {
        val radius = handles(hole).single { it.name == HandleName.RADIUS }
        assertEquals(0.0, radius.direction dot sample.view.camera.facing, 1e-9)
    }

    /** Report 582. A radius handle stands at the end of its radius dimension. */
    @Test
    fun aRadiusHandleStandsWhereItsRadiusSizeEnds() {
        sample.view.select(Selection.Feature(hole))
        val radius = handles(hole).single { it.name == HandleName.RADIUS }
        val drawn = drivenSizes(sample.part.feature(hole), sample.evaluation.parameters.inScope, sample.view.camera)
        val size = drawn.single { it.label == SizeField.RADIUS.label }.annotation as dittocad.viewport.Annotation.Radius
        assertTrue((radius.at - size.to).length < 1e-9, "the arrow at ${radius.at}, the radius ends at ${size.to}")
    }

    /** Report 583. A radius dragged is shown once. */
    @Test
    fun aRadiusDraggedOnAPickedRoundFaceIsShownOnce() {
        val side = sample.scene.faces.first { makerOf(it.face.name) == hole && it.face.surface is dittocad.kernel.geometry.Cylinder }
        sample.view.select(Selection.Faces(listOf(side)))
        val radius = handles(hole).single { it.name == HandleName.RADIUS }
        sample.view.dragging = LiveDrag(radius, radius.length + 1.0, Snap.ZOOM)
        val shown = drivenSizes(sample.part.feature(hole), sample.evaluation.parameters.inScope, sample.view.camera)
            .filter { it.label == SizeField.RADIUS.label }
        assertEquals(emptyList(), dragSize(sample, shown), "the radius shown follows the drag; no second one is drawn")
        assertEquals(1, dragSize(sample, emptyList()).size, "with none shown, the drag draws its own")
        val own = mainSizes(side, { Over.AIR }, sample.view.camera.up, Units.onModel).orEmpty()
            .filterIsInstance<dittocad.viewport.Annotation.Radius>()
        assertTrue(own.isNotEmpty() && own.all { drawnDriven(it, shown, blended = false) }, "the face's own radius is not drawn beside it")
    }

    @Test
    fun aFeatureShowsTheHandleOfEachSizeThatFacesTheViewer() = uiTest {
        sample.view.select(Selection.Feature(hole))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        // Seen from above, the cut's top, where it starts, faces the viewer; its bottom does not.
        onNodeWithTag("$DRAG_HANDLE:${HandleName.START}").assertExists()
        onNodeWithTag("$DRAG_HANDLE:${HandleName.DISTANCE}").assertDoesNotExist()
        onNodeWithTag("$DRAG_HANDLE:${HandleName.RADIUS}").assertExists()
    }

    @Test
    fun aPressHeldStillAndLetGoChangesNothingAndPicksNothing() = uiTest {
        sample.view.select(Selection.Feature(hole))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$DRAG_HANDLE:$holeDepth").performMouseInput {
            moveTo(center)
            press()
            advanceEventTime(1_000)
            release()
        }
        waitForIdle()
        assertEquals("-40 mm", distanceOf(hole))
        assertEquals(null, sample.view.reaching, "a long still hold is no click")
    }

    @Test
    fun aCodeVolumesFlatFaceHasAHandleMovingItAndNoHandleThatCannotDrag() = uiTest {
        sample.view.select(sample.scene.faces.first { makerOf(it.face.name) == FeatureId("F2") && it.face.surface is Plane })
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        val shown = assertNotNull(handlesShown(sample), "the code volume's flat face moves (report 4b)").second
        assertTrue(shown.all { it.drags }, "a handle that cannot drag is never shown (report 65)")
        // The face's own place, held by the code volume: no extension of it (report 166).
        onAllNodes(hasTestTag("$DRAG_HANDLE:${HandleName.DISTANCE}")).assertCountEquals(1)
        onAllNodes(hasTestTag("$DRAG_HANDLE:${HandleName.FACE_MOVE}")).assertCountEquals(0)
    }

    @Test
    fun aHeldHandleKeepsItsPlaceOnItsFaceAndMovesOnlyAlongItsArrow() {
        val pressed = handles(plate).first { it.name == HandleName.DISTANCE }
        val held = HeldHandles()
        held.steady(plate to listOf(pressed), null)
        val drag = LiveDrag(pressed, pressed.length + 5.0, Snap.ZOOM)
        // The face grew 5 out, and its middle moved 30 across it: the handle goes the 5 and stays where it was across.
        val now = pressed.movedTo(
            pressed.at + pressed.direction * 5.0 + Vec3(30.0, 0.0, 0.0) - pressed.direction * (Vec3(30.0, 0.0, 0.0) dot pressed.direction),
        )
        val steady = checkNotNull(held.steady(plate to listOf(now), drag)).second.single()
        assertEquals(pressed.at + pressed.direction * 5.0, steady.at)
        assertEquals(now.at, checkNotNull(held.steady(plate to listOf(now), null)).second.single().at, "let go, it is where its face is")
    }

    @Test
    fun aSelectedFaceShowsItsOwnSizesToEditByAClick() = uiTest {
        sample.view.select(sample.scene.faces.first { it.body == "F1" && it.face.name.value.startsWith("F1.top") })
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$DRIVEN_SIZE:${SizeField.WIDTH.label}").assertExists()
        onNodeWithTag("$DRIVEN_SIZE:${SizeField.HEIGHT.label}").assertExists()
        onNodeWithTag("$DRIVEN_SIZE:${SizeField.DISTANCE.label}").assertDoesNotExist()
    }
}

/** How far each drag in [HandlesTest.aSecondDragMovesAsFarAsTheFirstForTheSameTravel] goes, and in how many moves. */
private const val TRAVEL_MILLIMETRES = 14f
private const val TRAVEL_STEPS = 6
