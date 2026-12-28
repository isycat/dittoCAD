package dittocad.ui

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.JointKind
import dittocad.model.document.Operation
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Joining
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import dittocad.viewport.Ray
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Two parts joined by picking a face of each with the document looked at whole: placed so the joint holds, and drawn so. */
class JoinTest {
    private val p2 = PartId("P2")

    /** A 40 x 40 x 10 plate with a hole of radius 5 at its middle, and a pin of radius 5, 30 long, standing apart. */
    private val session = Session(
        Document().updatingPart(PartId("P1")) { part ->
            part.adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "10 mm")).first
                .adding(
                    "hole",
                    ExtrudeFeature(
                        ProfileDefinition.Circle("5 mm"),
                        "-20 mm",
                        origin = listOf("20 mm", "20 mm", "15 mm"),
                        operation = Operation.Cut(),
                    ),
                ).first
        }.addingPart("Pin").let { (document, pin) ->
            document.updatingPart(pin) { part ->
                part.adding(
                    "pin",
                    ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "30 mm", origin = listOf("100 mm", "50 mm", "0 mm")),
                ).first
            }
        },
        "pinned",
    ).also { it.view.enterPart(null) }

    private fun round(part: String): FaceKey =
        session.view.shown.faces.single { it.face.surface is Cylinder && session.view.drawing.partOf(it.body).value == part }

    @Test
    fun aPinsSideAndTheHolesWallPickedAreJoinedConcentricAndThePinIsDrawnInTheHole() {
        // A click on the plate's hole picks the plate whole; one added on the pin's side picks the pin too, by that face.
        session.view.select(round("P1"))
        assertEquals(Selection.Part(PartId("P1")), session.view.selection)
        session.view.select(round("P2"), adding = true)
        assertEquals(2, session.facesPickedToJoin()?.toList()?.size)
        assertTrue(Workspace(session).runCommand(Commands.JOIN))
        assertEquals(JointKind.CONCENTRIC, session.document.joints.single().holds)
        assertNull(session.joined().problems[0])
        val axis = (drawnSurface(round("P2")) as Cylinder).frame
        assertTrue(((axis.origin - Vec3(20.0, 20.0, 0.0)) cross Vec3.Z).length < 1e-6, "drawn on the hole's axis: ${axis.origin}")
        assertTrue(session.document.places.any { it.part == p2 }, "where it went is kept")
    }

    @Test
    fun twoFacesOfOnePartAreNotJoined() {
        val top = session.view.shown.faces.first { it.face.name.value == "F1.top" && session.view.drawing.partOf(it.body).value == "P1" }
        session.view.select(top)
        session.view.select(round("P1"), adding = true)
        assertEquals(Selection.Empty, session.view.selection, "a face of the part picked, added, takes the part out (regression case 625)")
        assertTrue(!Workspace(session).runsOnPicks(Commands.JOIN))
    }

    @Test
    fun aPinJoinedInTheHoleDraggedUpSlidesUpItsAxisAsOneUndo() {
        session.view.select(round("P1"))
        session.view.select(round("P2"), adding = true)
        assertTrue(Workspace(session).runCommand(Commands.JOIN))
        val pin = round("P2")
        session.view.select(Selection.Part(p2))
        // Seen from the side, along Y: grabbed at the pin's middle, then pulled 25 up.
        val middle = session.drawnMiddle(pin)
        val facing = Vec3(0.0, -1.0, 0.0)
        val drag = assertNotNull(session.partDragAt(Pick.OnFace(pin), Ray(middle + Vec3(0.0, 200.0, 0.0), -facing), facing))
        val before = (drawnSurface(round("P2")) as Cylinder).frame.origin
        session.dragPart(drag, Ray(middle + Vec3(0.0, 200.0, 25.0), -facing))
        session.endGesture()
        val after = (drawnSurface(round("P2")) as Cylinder).frame.origin
        assertEquals(before.z + 25.0, after.z, 0.1, "up the hole's axis")
        assertTrue(((after - Vec3(20.0, 20.0, 0.0)) cross Vec3.Z).length < 1e-6, "still in the hole")
        session.undo()
        assertEquals(before.z, (drawnSurface(round("P2")) as Cylinder).frame.origin.z, 1e-6, "one undo puts it back")
    }

    @Test
    fun theFirstPartIsDraggedAsAnyOtherAndIsDrawnWhereItGoes() {
        // Report 654: every part can be moved, the first too.
        val plate = round("P1")
        val before = (drawnSurface(plate) as Cylinder).frame.origin
        session.view.select(Selection.Part(PartId("P1")))
        assertEquals(listOf<Mover>(Mover.Part(PartId("P1"))), session.moversOf(), "the move handles show on it")
        val drag = assertNotNull(session.partDragAt(Pick.OnFace(plate), Ray(Vec3(0.0, 0.0, 100.0), -Vec3.Z), Vec3.Z))
        session.dragPart(drag, Ray(Vec3(30.0, 0.0, 100.0), -Vec3.Z))
        session.endGesture()
        val after = (drawnSurface(round("P1")) as Cylinder).frame.origin
        assertEquals(30.0, after.x - before.x, 1e-6, "drawn where it went: ${session.document.places}")
        assertTrue(session.document.places.any { it.part == PartId("P1") }, "kept")
    }

    @Test
    fun aPinInTheHoleSaysItSlidesAndTurnsAndBetweenSlideStopsIsDraggedNoFurtherThanTheFarOne() {
        session.view.select(round("P1"))
        session.view.select(round("P2"), adding = true)
        assertTrue(Workspace(session).runCommand(Commands.JOIN))
        assertEquals("Slides along Z, turns about Z", session.freedomOf(p2))
        assertEquals("Moves freely: the parts joined to it follow", session.freedomOf(PartId("P1")))
        session.view.select(Selection.Part(p2))
        assertTrue(annotationsOf(session).any { it.text == "Slides along Z, turns about Z" }, "said on the model too")
        val marks = annotationsOf(session)
        val slide = marks.filterIsInstance<dittocad.viewport.Annotation.Span>().single { it.text == "slides" }
        assertTrue(((slide.to - slide.from) cross Vec3.Z).length < 1e-6, "an arrow along the pin's axis")
        val turn = marks.filterIsInstance<dittocad.viewport.Annotation.Angle>().single { it.text == "turns" }
        assertTrue(((turn.vertex - Vec3(20.0, 20.0, 0.0)) cross Vec3.Z).length < 1e-4, "an arc round the pin's axis: ${turn.vertex}")
        // The plate's top, then the pin's end: stops from where the end is now to 0, typed then to 5 above the top.
        val top = session.view.shown.faces.single { it.face.name.value == "F1.top" && session.view.drawing.partOf(it.body).value == "P1" }
        val end = session.view.shown.faces.single { it.face.name.value == "F1.bottom" && session.view.drawing.partOf(it.body) == p2 }
        session.view.select(top)
        session.view.select(end, adding = true)
        assertTrue(Workspace(session).runCommand(Commands.ADD_STOPS))
        val stops = session.document.joints.last()
        assertEquals(JointKind.SLIDE_STOPS, stops.holds)
        assertNull(session.setJoints(session.document.joints.dropLast(1) + stops.copy(value = "-20 mm", upTo = "5 mm")))
        val pin = round("P2")
        session.view.select(Selection.Part(p2))
        val middle = session.drawnMiddle(pin)
        val facing = Vec3(0.0, -1.0, 0.0)
        val drag = assertNotNull(session.partDragAt(Pick.OnFace(pin), Ray(middle + Vec3(0.0, 200.0, 0.0), -facing), facing))
        session.dragPart(drag, Ray(middle + Vec3(0.0, 200.0, 100.0), -facing))
        session.endGesture()
        val bottom = session.view.shown.faces.single { it.face.name.value == "F1.bottom" && session.view.drawing.partOf(it.body) == p2 }
        assertEquals(15.0, (drawnSurface(bottom) as Plane).frame.origin.z, 1e-3, "its end stopped 5 above the top")
    }

    @Test
    fun aPinsSideAndThePlatesTopPickedRestTheOneOnTheOther() {
        val top = session.view.shown.faces.single { it.face.name.value == "F1.top" && session.view.drawing.partOf(it.body).value == "P1" }
        session.view.select(top)
        session.view.select(round("P2"), adding = true)
        assertTrue(Workspace(session).runCommand(Commands.JOIN))
        assertEquals(JointKind.TANGENT, session.document.joints.single().holds)
        assertEquals(15.0, (drawnSurface(round("P2")) as Cylinder).frame.origin.z, 1e-6, "its axis its radius above the top")
    }

    @Test
    fun aJointThatCannotHoldIsAFailureOnTheModelThatCanBeRemoved() {
        session.view.select(round("P1"))
        session.view.select(round("P2"), adding = true)
        assertTrue(Workspace(session).runCommand(Commands.JOIN))
        // Made to hold flat faces against each other, which a pin's side and a hole's wall are not.
        assertNull(session.setJoints(listOf(session.document.joints.single().copy(holds = JointKind.MATE))))
        val failure = session.failures().single { it.what.endsWith("does not hold") }
        assertTrue(failure.at.isNotEmpty(), "drawn at its faces")
        failure.fixes.first { it.label.startsWith("Remove") }.apply()
        assertTrue(session.document.joints.isEmpty())
        assertTrue(session.failures().none { it.what.endsWith("does not hold") })
    }

    @Test
    fun aPinLetGoOverTheHoleOffersAConcentricJointThatIsMadeWhenTaken() {
        session.view.select(Selection.Part(p2))
        val pin = round("P2")
        val middle = session.drawnMiddle(pin)
        val facing = Vec3(0.0, 0.0, -1.0)
        val drag = assertNotNull(session.partDragAt(Pick.OnFace(pin), Ray(middle + Vec3(0.0, 0.0, 200.0), -facing), facing))
        // Let go half a millimetre off the hole's axis, seen from above.
        val shift = Vec3(20.5, 20.0, 0.0) - (drawnSurface(pin) as Cylinder).frame.origin.let { Vec3(it.x, it.y, 0.0) }
        session.dragPart(drag, Ray(middle + shift + Vec3(0.0, 0.0, 200.0), -facing))
        session.endGesture()
        session.offerJoint(p2)
        assertEquals(JointKind.CONCENTRIC, assertNotNull(session.view.jointOffer).holds)
        assertTrue(session.document.joints.isEmpty(), "offered, not made")
        session.acceptJointOffer()
        assertNull(session.view.jointOffer)
        assertEquals(JointKind.CONCENTRIC, session.document.joints.single().holds)
        val axis = (drawnSurface(round("P2")) as Cylinder).frame.origin
        assertTrue(((axis - Vec3(20.0, 20.0, 0.0)) cross Vec3.Z).length < 1e-6, "now on the hole's axis: $axis")
    }

    @Test
    fun aPinDraggedNearTheHoleSnapsOntoItsAxisAsItGoesAndLettingGoOffersThatJoint() {
        session.view.select(Selection.Part(p2))
        val pin = round("P2")
        val middle = session.drawnMiddle(pin)
        val facing = Vec3(0.0, 0.0, -1.0)
        // Let pass through the plate on its way, and a pixel a tenth of a millimetre: the pin snaps within the hole's radius of its axis.
        session.view.dragThrough = true
        val drag = assertNotNull(
            session.partDragAt(Pick.OnFace(pin), Ray(middle + Vec3(0.0, 0.0, 200.0), -facing), facing) { 0.1 },
        )
        val axisNow = { (drawnSurface(round("P2")) as Cylinder).frame.origin.let { Vec3(it.x, it.y, 0.0) } }
        val toHole = Vec3(20.0, 20.0, 0.0) - axisNow()
        // Eight millimetres off the axis, past the hole's edge: too far to snap, the pin goes where it is dragged.
        session.dragPart(drag, Ray(middle + toHole + Vec3(8.0, 0.0, 200.0), -facing))
        assertNull(drag.snapped)
        assertEquals(28.0, axisNow().x, 1e-6)
        assertTrue(session.partDragSnapShown().isEmpty(), "nothing snapped, nothing said on the model")
        // Three millimetres off, over the hole: it snaps onto the axis while still dragged, and nothing is made yet.
        session.dragPart(drag, Ray(middle + toHole + Vec3(3.0, 0.0, 200.0), -facing))
        assertEquals(JointKind.CONCENTRIC, assertNotNull(drag.snapped).holds)
        assertTrue((axisNow() - Vec3(20.0, 20.0, 0.0)).length < 1e-6, "on the hole's axis as it is dragged: ${axisNow()}")
        assertTrue(session.document.joints.isEmpty())
        // The joint snapped to is said at the hole's wall as the drag goes on.
        val said = session.partDragSnapShown().single() as Annotation.Note
        assertEquals("Snaps: ${JointKind.CONCENTRIC.word}", said.text)
        assertTrue((said.at - session.drawnMiddle(round("P1"))).length < 1e-6)
        session.endGesture()
        session.offerJoint(p2, drag.snapped)
        assertEquals(JointKind.CONCENTRIC, assertNotNull(session.view.jointOffer).holds)
        session.acceptJointOffer()
        assertEquals(JointKind.CONCENTRIC, session.document.joints.single().holds)
        assertNull(session.joined().problems[0])
    }

    @Test
    fun twoPartsPickedWholeShowTheLeastClearanceBetweenThem() {
        session.view.select(Selection.Rows(listOf(Selection.Part(PartId("P1")), Selection.Part(p2))))
        // The pin's axis at (100, 50), radius 5; the plate's nearest corner at (40, 40).
        val expected = kotlin.math.hypot(60.0, 10.0) - 5.0
        val found = assertNotNull(session.partClearance())
        assertTrue(found.exact)
        assertEquals(expected, found.distance, 1e-7)
        assertTrue(assertNotNull(session.partClearanceText()).isNotEmpty())
        val before = session.clearance.measured
        session.partClearance()
        assertEquals(before, session.clearance.measured, "asked again of the same scene, nothing is measured anew")
        assertTrue(before <= 20, "faces far apart measured only where their boxes are near: $before pairs")
    }

    @Test
    fun onlyTheLatestDragStepCanShowAnOverlapAndNoneAfterRelease() {
        val waiting = ArrayDeque<() -> Unit>()
        val engine = object : Evaluations by EvaluateNow {
            override fun <T : Any> runAside(work: () -> T, done: (T) -> Unit) {
                waiting.addLast { done(work()) }
            }
        }
        val moving = Session(session.document, "moving", evaluations = engine)
        moving.view.enterPart(null)
        moving.view.select(Selection.Part(p2))
        val drag = PartDrag(p2, Vec3(100.0, 50.0, 0.0), Vec3.ZERO, Vec3.Z, 0.0)
        fun move(x: Double) = moving.dragPart(drag, Ray(Vec3(x, 30.0, 100.0), -Vec3.Z), through = true)
        fun finish() {
            while (waiting.isNotEmpty()) waiting.removeFirst()()
        }
        move(30.0)
        assertEquals(0, moving.dragOverlap.compared)
        move(60.0)
        finish()
        assertEquals("Passing through parts", moving.view.partDragSays?.second)
        move(30.0)
        finish()
        assertTrue(Units.shown.volume(PI * 250.0) in assertNotNull(moving.view.partDragSays).second)
        move(31.0)
        moving.endGesture()
        finish()
        assertEquals(1, moving.dragOverlap.compared)
    }

    @Test
    fun aPinPickedOverTheHoleIsOfferedItsJointOnlyWhenJoinIsAsked() {
        session.view.select(Selection.Part(p2))
        val pin = round("P2")
        val middle = session.drawnMiddle(pin)
        val facing = Vec3(0.0, 0.0, -1.0)
        val drag = assertNotNull(session.partDragAt(Pick.OnFace(pin), Ray(middle + Vec3(0.0, 0.0, 200.0), -facing), facing))
        val shift = Vec3(20.5, 20.0, 0.0) - (drawnSurface(pin) as Cylinder).frame.origin.let { Vec3(it.x, it.y, 0.0) }
        session.dragPart(drag, Ray(middle + shift + Vec3(0.0, 0.0, 200.0), -facing))
        session.endGesture()
        assertNull(session.view.jointOffer, "letting go offers nothing unasked")
        assertTrue(Workspace(session).runCommand(Commands.JOIN))
        assertEquals(JointKind.CONCENTRIC, assertNotNull(session.view.jointOffer).holds)
        assertTrue(session.document.joints.isEmpty(), "offered, not made")
    }

    @Test
    fun aPinLetGoFarFromAnythingIsOfferedNoJoint() {
        session.view.select(Selection.Part(p2))
        session.offerJoint(p2)
        assertNull(session.view.jointOffer)
    }

    @Test
    fun twoPartsPickedWholeAreHeldAsOneAtTheirOrigins() {
        session.view.select(Selection.Rows(listOf(Selection.Part(PartId("P1")), Selection.Part(p2))))
        assertTrue(Workspace(session).runCommand(Commands.JOIN))
        val joint = session.document.joints.single()
        assertEquals(JointKind.FIXED, joint.holds)
        assertTrue(joint.a.isOrigin && joint.b.isOrigin, "at the origins: $joint")
        assertNull(session.joined().problems[0])
        assertTrue(session.joined().placements.getValue(p2).point(Vec3.ZERO).length < 1e-6, "the pin's origin on the plate's")
    }

    @Test
    fun slideStopsHeldAtASizeSetThePinThereAndASweepLeavesItAsItWas() {
        session.view.select(round("P1"))
        session.view.select(round("P2"), adding = true)
        assertTrue(Workspace(session).runCommand(Commands.JOIN))
        val top = session.view.shown.faces.single { it.face.name.value == "F1.top" && session.view.drawing.partOf(it.body).value == "P1" }
        val end = session.view.shown.faces.single { it.face.name.value == "F1.bottom" && session.view.drawing.partOf(it.body) == p2 }
        session.view.select(top)
        session.view.select(end, adding = true)
        assertTrue(Workspace(session).runCommand(Commands.ADD_STOPS))
        assertNull(
            session.setJoints(session.document.joints.dropLast(1) + session.document.joints.last().copy(value = "-20 mm", upTo = "5 mm")),
        )
        fun bottom() = (
            drawnSurface(
                session.view.shown.faces.single {
                    it.face.name.value == "F1.bottom" && session.view.drawing.partOf(it.body) == p2
                },
            )
                as Plane
            ).frame.origin.z
        session.drive(1, "3 mm")
        assertEquals(13.0, bottom(), 1e-3, "its end held 3 above the top")
        val held = session.document
        kotlinx.coroutines.runBlocking { session.sweep(1) }
        assertEquals(held, session.document, "a sweep leaves it as it was")
        session.undo()
        assertNull(session.document.joints[1].at, "the sweep was no edit: one undo takes back the size")
    }

    @Test
    fun aSweepStopsWhereThePinRunsIntoABlockOverItAndTurnsBack() {
        session.view.select(round("P1"))
        session.view.select(round("P2"), adding = true)
        assertTrue(Workspace(session).runCommand(Commands.JOIN))
        val top = session.view.shown.faces.single { it.face.name.value == "F1.top" && session.view.drawing.partOf(it.body).value == "P1" }
        val end = session.view.shown.faces.single { it.face.name.value == "F1.bottom" && session.view.drawing.partOf(it.body) == p2 }
        session.view.select(top)
        session.view.select(end, adding = true)
        assertTrue(Workspace(session).runCommand(Commands.ADD_STOPS))
        assertNull(
            session.setJoints(session.document.joints.dropLast(1) + session.document.joints.last().copy(value = "-20 mm", upTo = "5 mm")),
        )
        session.drive(1, "-20 mm")
        // A block over the hole, 32 mm above the plate's top: the pin, 30 long, meets it once its end is 2 mm up.
        val (more, block) = session.document.addingPart("Block")
        session.changeDocument(
            more.updatingPart(block) {
                it.adding(
                    "block",
                    ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "5 mm", origin = listOf("0 mm", "0 mm", "42 mm")),
                ).first
            },
        )
        val held = session.document
        kotlinx.coroutines.runBlocking { session.sweep(1) }
        assertEquals("Stopped where Pin runs into Block", session.view.stopped)
        assertEquals(held, session.document, "a sweep leaves it as it was")
    }

    @Test
    fun aPinDraggedIntoThePlatesSolidStopsShortUnlessLetThroughAndAClearStepAsksNothing() {
        session.view.select(Selection.Part(p2))
        val pin = round("P2")
        val middle = session.drawnMiddle(pin)
        val facing = Vec3(0.0, 0.0, -1.0)
        val drag = assertNotNull(session.partDragAt(Pick.OnFace(pin), Ray(middle + Vec3(0.0, 0.0, 200.0), -facing), facing) { 0.1 })
        val axisNow = { (drawnSurface(round("P2")) as Cylinder).frame.origin.let { Vec3(it.x, it.y, 0.0) } }
        val axisAtStart = axisNow()
        val at = { x: Double, y: Double -> Ray(middle + (Vec3(x, y, 0.0) - axisAtStart) + Vec3(0.0, 0.0, 200.0), -facing) }
        // Still clear of the plate's box: nothing is asked whether it lies inside the plate.
        val asked = dittocad.model.evaluation.Collisions.pointsAsked
        session.dragPart(drag, at(60.0, 30.0))
        assertEquals(asked, dittocad.model.evaluation.Collisions.pointsAsked, "boxes apart: no point asked")
        assertEquals(60.0, axisNow().x, 1e-6)
        // Into the plate's solid, away from its hole: the step is not taken.
        session.dragPart(drag, at(30.0, 32.0))
        assertTrue(drag.blocked)
        assertEquals(60.0, axisNow().x, 1e-6, "stopped where it was")
        assertEquals("Pin" to "Stopped: runs into Part 1. Hold Alt to pass through parts", session.view.partDragSays)
        // Alt held, it passes, while held.
        session.dragPart(drag, at(30.0, 31.0), through = true)
        assertEquals(30.0, axisNow().x, 1e-6)
        val note = assertNotNull(session.view.partDragSays).second
        assertTrue(note.startsWith("Passing through parts: in Part 1"))
        assertTrue(Units.shown.volume(PI * 5.0 * 5.0 * 10.0) in note, note)
        session.dragPart(drag, at(60.0, 30.0))
        assertTrue(Units.shown.volume(PI * 5.0 * 5.0 * 10.0) !in assertNotNull(session.view.partDragSays).second)
        session.dragPart(drag, at(30.0, 32.0))
        assertEquals(60.0, axisNow().x, 1e-6, "let go of Alt, it stops again")
        // Let through by the palette's toggle, it goes.
        assertTrue(Workspace(session).runCommand(Commands.DRAG_THROUGH))
        session.dragPart(drag, at(30.0, 32.0))
        assertEquals(30.0, axisNow().x, 1e-6)
        session.endGesture()
    }

    @Test
    fun aHingeHeldAtAnAngleTurnsThePinAndASweepLeavesItAsItWas() {
        session.view.select(round("P1"))
        session.view.select(round("P2"), adding = true)
        assertTrue(Workspace(session).runCommand(Commands.JOIN))
        val hinge = session.document.joints.single().copy(holds = JointKind.HINGE, value = "0 deg", upTo = "90 deg")
        assertNull(session.setJoints(listOf(hinge)))
        session.drive(0, "30 deg")
        assertEquals("30 deg", session.document.joints.single().at)
        assertNull(session.joined().problems[0])
        val held = session.document
        kotlinx.coroutines.runBlocking { session.sweep(0) }
        assertEquals(held, session.document, "a sweep leaves it as it was")
    }

    @Test
    fun aPinFreeOfJointsDraggedWithCtrlTurnsAboutItsMiddleAsThePointerGoesRound() {
        session.view.select(Selection.Part(p2))
        val pin = round("P2")
        val middle = session.drawnMiddle(pin)
        val facing = Vec3(0.0, 0.0, -1.0)
        val drag = assertNotNull(session.partDragAt(Pick.OnFace(pin), Ray(middle + Vec3(0.0, 0.0, 200.0), -facing), facing) { 0.1 })
        val axis = (drawnSurface(pin) as Cylinder).frame.origin.let { Vec3(it.x, it.y, middle.z) }
        val ray = { x: Double, y: Double -> Ray(axis + Vec3(x, y, 200.0), -facing) }
        // Round its axis from +X to +Y, Ctrl held: a quarter turn, its axis where it was.
        session.dragPart(drag, ray(20.0, 0.0), turning = true)
        session.dragPart(drag, ray(14.0, 14.0), turning = true)
        session.dragPart(drag, ray(0.0, 20.0), turning = true)
        val placed = dittocad.model.evaluation.Joining.placementOf(session.document, p2)
        assertEquals(1.0, placed.direction(Vec3.X).y, 1e-6, "turned a quarter turn: ${placed.direction(Vec3.X)}")
        val now = (drawnSurface(round("P2")) as Cylinder).frame.origin
        assertEquals(axis.x, now.x, 1e-6)
        assertEquals(axis.y, now.y, 1e-6)
        assertEquals("Turning Pin", session.view.partDragSays?.first)
        // Ctrl let go, it follows the pointer again from where it is held, without a jump.
        session.dragPart(drag, ray(0.0, 20.0))
        assertEquals(axis.x, (drawnSurface(round("P2")) as Cylinder).frame.origin.x, 1e-6)
        session.endGesture()
    }

    @Test
    fun aJointTheOthersAlreadyHoldIsMarkedOnTheModelWhereItsFacesAre() {
        session.view.select(round("P1"))
        session.view.select(round("P2"), adding = true)
        assertTrue(Workspace(session).runCommand(Commands.JOIN))
        val concentric = session.document.joints.single()
        // Held fast too, where it stands: the concentric joint now holds nothing more.
        val fixed = concentric.copy(name = "Held", holds = JointKind.FIXED)
        assertNull(session.setJoints(listOf(concentric, fixed)))
        assertEquals(setOf(0), session.joined().redundant)
        val marks = session.redundantShown(p2).filterIsInstance<Annotation.Note>()
        assertEquals(listOf("${concentric.name}: $REDUNDANT"), marks.map { it.text })
        assertTrue(marks.single().at.let { (it - session.drawnMiddle(round("P1"))).length < 1e-6 }, "at the joint's first face")
        session.view.select(Selection.Part(p2))
        assertTrue(session.freedomShown(p2).containsAll(marks), "shown with how the part can move")
    }

    /**
     * Owner, 2026-11-26 (PERF-57): the joint offered on letting go, worked out aside, is the one weighing every pair of
     * faces found, for a pin let go at many places and turns over the plate and beside it.
     */
    @Test
    fun theJointOfferedOnLettingGoIsTheOneWeighingEveryPairFound() {
        val places = listOf(-6.0, 0.0, 5.0, 20.0, 20.5, 26.0, 40.0, 45.0).flatMap { x ->
            listOf(0.0, 20.0, 40.0).flatMap { y ->
                listOf(-30.0, 0.0, 10.0, 11.0).flatMap { z -> listOf(false, true).map { turned -> Vec3(x - 100.0, y - 50.0, z) to turned } }
            }
        }
        val offered = places.count { (where, turned) -> offersAsEveryPair(where, turned) }
        assertTrue(offered > 4, "enough offered to tell: $offered")
    }

    /**
     * Whether part 2, let go at [where], [turned] a quarter about X or not, is offered a joint; failing where the offer
     * is not the one weighing every pair finds.
     */
    private fun offersAsEveryPair(where: Vec3, turned: Boolean): Boolean {
        val at = Transform.translation(where) after (if (turned) Transform.rotation(Vec3.X, PI / 2) else Transform.IDENTITY)
        session.changeDocument(Joining.placing(session.document, mapOf(p2 to at)))
        val faces = session.view.shown.faces.filterNot { it.body.startsWith(COLLISION) }
        val (mine, theirs) = faces.partition { session.view.drawing.partOf(it.body) == p2 }
        val every = mine.flatMap { one -> theirs.mapNotNull { other -> everyPairFit(other, one)?.let { Triple(other, one, it) } } }
            .minByOrNull { it.third.second }
        val best = JointSearch(mine, theirs) { true }.best
        assertEquals(every?.let { Triple(it.first, it.second, it.third.first) }, best, "at $where, turned $turned")
        return every != null
    }

    // The joint search on letting go as it was before it was narrowed, every pair weighed: the answer it must give.
    private fun everyPairFit(a: FaceKey, b: FaceKey): Pair<JointKind, Double>? {
        val (one, other) = drawnSurface(a) to drawnSurface(b)
        val aligned = kotlin.math.cos(3.0 * PI / 180.0)
        return when {
            one is Plane && other is Plane -> {
                val facing = (one.frame.z dot other.frame.z) * (if (a.face.forward == b.face.forward) 1.0 else -1.0)
                val gap = kotlin.math.abs(one.signedDistance(session.drawnMiddle(b)))
                val across = (session.drawnMiddle(b) - session.drawnMiddle(a)).let { it - one.frame.z * (it dot one.frame.z) }.length
                (JointKind.MATE to gap).takeIf { facing <= -aligned && gap <= 2.0 && across <= reachOf(a) + reachOf(b) }
            }
            one is Cylinder && other is Cylinder -> {
                val along = kotlin.math.abs(one.frame.z dot other.frame.z)
                val off = (other.frame.origin - one.frame.origin).let { it - one.frame.z * (it dot one.frame.z) }.length
                (JointKind.CONCENTRIC to off).takeIf { along >= aligned && off <= minOf(one.radius, other.radius) }
            }
            else -> null
        }
    }

    // A face's surface where it is drawn: its volume's own, carried through the volume's placement.
    private fun drawnSurface(key: FaceKey): Surface = checkNotNull(session.view.shown.asDrawn(key).analytic)

    private fun reachOf(key: FaceKey): Double {
        val middle = faceMiddle(key)
        return key.face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.maxOfOrNull { it.distanceTo(middle) }
            ?: 0.0
    }
}
