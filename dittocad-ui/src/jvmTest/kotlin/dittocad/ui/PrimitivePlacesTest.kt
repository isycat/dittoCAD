package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.FaceKey
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Add box, Add cylinder and Add prism stand on what is picked (Model: attributes, links): on a flat face, out of it at
 * its centroid or at the point picked with it; at a point picked alone. Each is a link, so the solid follows the face
 * and the point. With nothing picked, at the origin as before. A prism is a regular polygon swept, its radius, sides,
 * angle and depth its own sizes.
 */
class PrimitivePlacesTest {
    private val session = Session(Part(), "parts")
    private val workspace = Workspace(session)

    private fun made(command: String): FeatureId {
        assertTrue(workspace.runCommand(command), "$command runs")
        workspace.runKeys("Enter")
        return session.part.features.last().id
    }

    private fun mass(feature: FeatureId) = MassProperties.of(session.evaluation.solids.getValue(BodyId.of(feature)))

    /** The flat face of [feature]'s volume square to Z, at [z]. */
    private fun faceAt(feature: FeatureId, z: Double): FaceKey = session.scene.faces.single { key ->
        key.body == BodyId.of(feature).value && key.plane?.frame?.let {
            abs(abs(it.z.z) - 1) < NEAR && abs(it.origin.z - z) < NEAR
        } == true
    }

    private fun assertNear(expected: Vec3, actual: Vec3, what: String) =
        assertTrue((expected - actual).length <= NEAR, "$what: expected $expected, got $actual")

    @Test
    fun aCylinderAddedOnAPickedFaceStandsOutOfItAtItsMiddle() {
        val box = made(Commands.ADD_BOX)
        session.view.select(Selection.Faces(listOf(faceAt(box, 20.0))))
        val cylinder = made(Commands.ADD_CYLINDER)
        assertNear(Vec3(10.0, 10.0, 30.0), mass(cylinder).centroid, "on the box's top, up out of it")
        assertTrue(session.document.snapLinks.any { it.handle.of == HandleOwner.Feature(cylinder) }, "linked to the face")
    }

    @Test
    fun aSolidOnAFaceFollowsTheFaceAsItMoves() {
        val box = made(Commands.ADD_BOX)
        session.view.select(Selection.Faces(listOf(faceAt(box, 20.0))))
        val cylinder = made(Commands.ADD_CYLINDER)
        session.update(box) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "35 mm")) }
        assertEquals(emptyList(), session.evaluation.problems)
        assertNear(Vec3(10.0, 10.0, 45.0), mass(cylinder).centroid, "still on the top, raised with it")
    }

    @Test
    fun aSolidOnASidewaysFaceRunsOutOfThatFace() {
        val box = made(Commands.ADD_BOX)
        val side = session.scene.faces.single { key ->
            key.body == BodyId.of(box).value && (key.face.surface as? Plane)?.frame?.let {
                abs(abs(it.z.x) - 1) < NEAR && abs(it.origin.x - 20.0) < NEAR
            } == true
        }
        session.view.select(Selection.Faces(listOf(side)))
        val cylinder = made(Commands.ADD_CYLINDER)
        assertNear(Vec3(30.0, 10.0, 10.0), mass(cylinder).centroid, "out of the box's +X side")
    }

    @Test
    fun aBoxAddedAtAPickedPointHasItsCornerThere() {
        val (next, point) = session.part.adding("p", ConstructionFeature(Datum.Point(listOf("5 mm", "6 mm", "7 mm"))))
        session.change(next)
        session.view.select(picked(datums = listOf(point)))
        val box = made(Commands.ADD_BOX)
        assertNear(Vec3(15.0, 16.0, 17.0), mass(box).centroid, "its corner at the point, unturned")
        session.change(
            session.part.updating(point) {
                it.copy(definition = ConstructionFeature(Datum.Point(listOf("0 mm", "0 mm", "50 mm"))))
            },
        )
        assertNear(Vec3(10.0, 10.0, 60.0), mass(box).centroid, "it follows the point")
    }

    @Test
    fun withNothingPickedASolidIsAddedAtTheOriginUnlinked() {
        val cylinder = made(Commands.ADD_CYLINDER)
        assertNear(Vec3(0.0, 0.0, 10.0), mass(cylinder).centroid, "at the origin")
        assertTrue(session.document.snapLinks.isEmpty(), "linked to nothing")
    }

    @Test
    fun aFaceOrAPointPickedOffersTheSolidsBesideTheSelection() {
        val box = made(Commands.ADD_BOX)
        session.view.select(Selection.Faces(listOf(faceAt(box, 20.0))))
        val offered = workspace.selectionActions().map { it.id }
        assertTrue(listOf(Commands.ADD_BOX, Commands.ADD_CYLINDER, Commands.ADD_PRISM).all { it in offered }, "$offered")
    }

    @Test
    fun aPrismIsARegularPolygonSweptWithItsRadiusSidesAngleAndDepth() {
        val prism = made(Commands.ADD_PRISM)
        val extrude = assertIs<ExtrudeFeature>(session.part.feature(prism).definition)
        val polygon = assertIs<ProfileDefinition.Polygon>(extrude.profile)
        assertEquals(ProfileDefinition.Polygon("10 mm", "6"), polygon)
        // A hexagon of radius 10, 20 deep: six triangles of side 10.
        assertEquals(6 * sqrt(3.0) / 4 * 100 * 20, mass(prism).volume, 1e-6)
        val inputs = checkNotNull(extrude.values(session, prism)).filterIsInstance<ToolInput.Size>().map { it.number }
        assertTrue(listOf(SizeField.RADIUS, SizeField.SIDES, SizeField.ANGLE, SizeField.DISTANCE).all { it in inputs }, "$inputs")
        session.setSize(prism, ToolInput.Size(SizeField.SIDES, "6"), "4")
        session.setSize(prism, ToolInput.Size(SizeField.ANGLE, "0 deg"), "45 deg")
        // A square of half-diagonal 10 turned 45 degrees: its sides along X and Y, 2 * 10 / sqrt(2) long.
        assertEquals(200.0 * 20, mass(prism).volume, 1e-6)
        val body = session.evaluation.solids.getValue(BodyId.of(prism))
        val xs = body.vertices.map { it.position.x }
        assertEquals(10 / sqrt(2.0), xs.max(), 1e-9, "its sides square to X once turned")
    }

    @Test
    fun aPrismOnAFaceStandsOnIt() {
        val box = made(Commands.ADD_BOX)
        session.view.select(Selection.Faces(listOf(faceAt(box, 20.0))))
        val prism = made(Commands.ADD_PRISM)
        assertNear(Vec3(10.0, 10.0, 30.0), mass(prism).centroid, "on the box's top")
    }

    @Test
    fun withItsToolOpenAFaceClickedStandsThePrismOnItAndAPointClickedMovesItThere() {
        val box = made(Commands.ADD_BOX)
        val (next, point) = session.part.adding("p", ConstructionFeature(Datum.Point(listOf("5 mm", "6 mm", "20 mm"))))
        session.change(next)
        session.view.select(Selection.Empty)
        assertTrue(workspace.runCommand(Commands.ADD_PRISM))
        val prism = session.part.features.last().id
        assertEquals(prism, session.view.inContext?.feature, "its tool open")
        val face = assertIs<Input.Place>(session.inputAt(prism, Under(Pick.OnFace(faceAt(box, 20.0)))), "a flat face places it")
        session.toggleInput(prism, face)
        assertNear(Vec3(10.0, 10.0, 30.0), mass(prism).centroid, "stood on the box's top, out of its middle")
        val there = assertIs<Input.Place>(session.inputAt(prism, Under(Pick.OnDatum(point))), "a point places it")
        session.toggleInput(prism, there)
        assertNear(Vec3(5.0, 6.0, 30.0), mass(prism).centroid, "moved to the point, still standing on the top")
        workspace.runKeys("Enter")
        session.update(box) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "35 mm")) }
        assertEquals(emptyList(), session.evaluation.problems)
        assertNear(Vec3(5.0, 6.0, 30.0), mass(prism).centroid, "held at the point it was moved to, which stays")
        assertEquals(null, session.inputAt(prism, Under(Pick.OnFace(faceAt(prism, 40.0)))), "never on its own face")
    }

    @Test
    fun aPrismsWallDraggedOutMovesEveryWallAlikeSoItStaysRegular() {
        val prism = made(Commands.ADD_PRISM)
        val wall = session.scene.faces.first { key ->
            key.body == BodyId.of(prism).value && (key.face.surface as? Plane)?.frame?.let { abs(it.z.z) < NEAR } == true
        }
        session.view.select(Selection.Faces(listOf(wall)))
        val (owner, handles) = checkNotNull(handlesShown(session)) { "a wall has a handle" }
        assertEquals(prism, owner, "the prism's own size, no face moved alone")
        val handle = handles.single()
        assertTrue(handle.name.startsWith(HandleName.SIDE), handle.name)
        val features = session.part.features.size
        session.dragTo(owner, checkNotNull(handle.drag(handle.length + 3.0)))
        assertEquals(features, session.part.features.size, "nothing added")
        val polygon = assertIs<ProfileDefinition.Polygon>(assertIs<ExtrudeFeature>(session.part.feature(prism).definition).profile)
        val radius = checkNotNull(lengthOf(polygon.radius, emptyMap()))
        assertEquals(10 + 3 / kotlin.math.cos(kotlin.math.PI / 6), radius, 1e-3, "its radius grown so each wall stands 3 mm further out")
        val walls = session.scene.faces.count { key ->
            key.body == BodyId.of(prism).value && (key.face.surface as? Plane)?.frame?.let { abs(it.z.z) < NEAR } == true
        }
        assertEquals(6, walls, "still six walls")
    }

    @Test
    fun aPrismPickedWholeHasAHandleOnEachWallAndNoneOffACorner() {
        val prism = made(Commands.ADD_PRISM)
        session.view.select(Selection.Feature(prism))
        val (owner, handles) = checkNotNull(handlesShown(session)) { "a prism picked has handles" }
        assertEquals(prism, owner)
        val names = handles.map { it.name }
        assertEquals(6, names.count { it.startsWith(HandleName.SIDE) }, "one on each wall, among $names")
        assertTrue(HandleName.RADIUS !in names, "no radius handle beside the walls' own, among $names")
    }

    @Test
    fun aRegularPrismsWallsShowTheConstraintTheirDragKeepsAndNoneOnceItIsRemoved() {
        val prism = made(Commands.ADD_PRISM)
        session.view.select(Selection.Feature(prism))
        val walls = { checkNotNull(handlesShown(session)).second.filter { it.name.startsWith(HandleName.SIDE) } }
        assertEquals(List(6) { Language.spoken.regular() }, walls().map { it.held }, "each wall shows Regular beside its head")
        val regular = session.part.feature(prism).definition.values(session, prism, null).orEmpty()
            .filterIsInstance<ToolInput.OnOff>().single { it.constraint }
        session.setDefinition(prism, regular.set(false))
        assertEquals(List(6) { null }, walls().map { it.held }, "removed, no wall shows it")
    }

    @Test
    fun withItsRegularConstraintRemovedAPrismsWallDragsAloneAndHeldAgainItIsRegular() {
        val prism = made(Commands.ADD_PRISM)
        val definition = session.part.feature(prism).definition
        val regular = assertIs<ToolInput.OnOff>(definition.values(session, prism, null).orEmpty().single { it.name == "regular" })
        assertTrue(regular.on && regular.constraint, "a new prism is held regular, a constraint its inspector lists")
        session.setDefinition(prism, regular.set(false))
        val loose = assertIs<ProfileDefinition.Polygon>(assertIs<ExtrudeFeature>(session.part.feature(prism).definition).profile)
        assertEquals(List(6) { "0 mm" }, loose.walls, "each wall where it stood")
        val wall = session.scene.faces.first { key ->
            key.body == BodyId.of(prism).value && (key.face.surface as? Plane)?.frame?.let { abs(it.z.z) < NEAR } == true
        }
        session.view.select(Selection.Faces(listOf(wall)))
        val (owner, handles) = checkNotNull(handlesShown(session)) { "a wall has a handle" }
        val handle = handles.single()
        val features = session.part.features.size
        session.dragTo(owner, checkNotNull(handle.drag(handle.length + 3.0)))
        assertEquals(features, session.part.features.size, "nothing added")
        val moved = assertIs<ProfileDefinition.Polygon>(assertIs<ExtrudeFeature>(session.part.feature(prism).definition).profile)
        assertEquals(loose.radius, moved.radius, "its radius as it was")
        assertEquals(1, moved.walls.count { checkNotNull(lengthOf(it, emptyMap())) != 0.0 }, "one wall moved, the rest where they were")
        assertEquals(3.0, moved.walls.maxOf { checkNotNull(lengthOf(it, emptyMap())) }, 1e-3, "that wall 3 mm further out")
        val held = assertIs<ToolInput.OnOff>(
            session.part.feature(prism).definition.values(session, prism, null).orEmpty().single { it.name == "regular" },
        )
        session.setDefinition(prism, held.set(true))
        val again = assertIs<ProfileDefinition.Polygon>(assertIs<ExtrudeFeature>(session.part.feature(prism).definition).profile)
        assertTrue(again.regular, "held again, regular once more")
    }

    @Test
    fun aSolidBeingMadeHasNothingToSuppressOrDeleteUntilItIsMade() {
        assertTrue(workspace.runCommand(Commands.ADD_PRISM))
        val prism = session.part.features.last().id
        assertEquals(prism, session.view.operation)
        assertTrue(session.operationMaking, "its tool opened as it was made: no suppress, no delete")
        workspace.runKeys("Enter")
        session.view.enter(session.view.editing, prism)
        assertTrue(!session.operationMaking, "opened again to edit, it can be suppressed or deleted")
    }

    private companion object {
        const val NEAR = 1e-6
    }
}
