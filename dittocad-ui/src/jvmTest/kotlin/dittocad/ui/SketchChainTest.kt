package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.ConstructionPick
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Link
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.linksOf
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import dittocad.viewport.Picking
import dittocad.viewport.drawnAt
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Volume, sketch, extrusion, linked (owner reports 251, 256, 266): a sketch is placed on every flat face of every kind
 * of volume and on every kind of construction plane, from every way in, linked to it; an extrusion of a sketch has a
 * handle on each wall, which changes the sketch; every link can be cut and made again from the menu.
 */
class SketchChainTest {
    private val session = Session(model(), "chain")
    private val workspace = Workspace(session)
    private val size = 800 to 600

    /** The commands the right-click menu and the action bar offer for the selection. */
    private fun offered() = workspace.commands.filter { it.forSelection && it.available(workspace) }.map { it.id }

    /** A flat top face of each volume the model has, by the feature that made the volume. */
    private fun topFaces(): List<FaceKey> = session.scene.bodies.mapNotNull { body ->
        session.scene.faces.filter { it.body == body.id && toolOf(it.body) == null }
            .filter { (it.face.surface as? Plane)?.let { plane -> outward(it, plane) dot Vec3.Z } == 1.0 }
            .maxByOrNull { (it.face.surface as Plane).frame.origin.z }
    }

    private fun outward(face: FaceKey, plane: Plane) = if (face.face.forward) plane.frame.z else -plane.frame.z

    /** The sketch the last command made, open. */
    private fun opened(): FeatureId = assertNotNull(session.view.sketch.feature, "the new sketch opens")

    private fun close() = session.view.sketch.open(null)

    @Test
    fun theModelHasAVolumeOfEveryKind() {
        val makers = session.scene.bodies.map { body -> session.part.feature(BodyId(body.id).creator).definition::class }.toSet()
        assertEquals(
            setOf(
                ExtrudeFeature::class,
                CodeFeature::class,
                RevolveFeature::class,
                MirrorFeature::class,
                PatternFeature::class,
            ),
            makers,
        )
        assertEquals(session.scene.bodies.size, topFaces().size, "each volume has a flat top face to sketch on")
    }

    @Test
    fun aSketchGoesOnEveryFlatFaceFromTheMenuTheBarAndSketchOnItLinkedToTheFace() {
        listOf(SketchCommands.SKETCH_ON, SketchCommands.NEW_SKETCH).forEach { way ->
            topFaces().forEach { face ->
                session.view.select(Selection.Faces(listOf(face)))
                assertTrue(SketchCommands.SKETCH_ON in offered(), "the menu offers to sketch on the face of ${face.body}")
                assertTrue(workspace.runCommand(way))
                val sketch = opened()
                assertLinkedTo(sketch, face)
                close()
            }
        }
    }

    @Test
    fun aFaceOfEveryVolumeKindIsNamedByWhatMadeIt() {
        topFaces().forEach { face ->
            val said = session.describe(linkTo(BodyId(face.body), face.face.name))
            // Each a top face, named by its side.
            assertTrue(said.startsWith("the top face") && "gone" !in said, "${face.body}: $said")
        }
    }

    @Test
    fun aClickWhilePlacingPutsTheSketchOnTheFlatFaceUnderThePointer() {
        topFaces().forEach { face ->
            session.view.select(Selection.Empty)
            assertTrue(workspace.runCommand(SketchCommands.NEW_SKETCH))
            assertTrue(session.view.sketch.placing, "with nothing picked, the sketch waits for its place")
            val centre = centreOf(face)
            val place = placeAt(lookingDownAt(centre), Offset(size.first / 2f, size.second / 2f))
            assertEquals(SketchPlace.OnFace(face), place, "looking down on ${face.body}'s top")
            session.newSketchAt(checkNotNull(place))
            assertLinkedTo(opened(), face)
            close()
        }
    }

    @Test
    fun aSketchGoesOnEveryKindOfConstructionPlaneFromEveryWayInLinkedToIt() {
        val face = topFaces().first { it.body == "F1" }
        val datums = listOf(
            Datum.Plane(SketchPlane.XZ, listOf("0 mm", "-100 mm", "0 mm")),
            ConstructionPick.ThroughPoints(
                listOf(listOf("0 mm", "0 mm", "-100 mm"), listOf("10 mm", "0 mm", "-100 mm"), listOf("0 mm", "10 mm", "-90 mm")),
            ),
            checkNotNull(ConstructionPicks.planeOn(face)),
        )
        datums.forEach { datum ->
            assertNotNull(session.addConstruction("plane", datum))
            val plane = (session.view.selection as Selection.Feature).id
            val frame = assertIs<DatumGeometry.Plane>(session.evaluation.datums[plane]).frame
            listOf(SketchCommands.SKETCH_ON, SketchCommands.NEW_SKETCH).forEach { way ->
                session.view.select(Selection.Feature(plane))
                assertTrue(SketchCommands.SKETCH_ON in offered(), "the menu offers to sketch on $datum")
                assertTrue(workspace.runCommand(way))
                assertOn(opened(), plane, frame)
                close()
            }
            // Placing: a click on the plane where it is drawn clear of the model and of the planes through the origin.
            session.view.select(Selection.Empty)
            assertTrue(workspace.runCommand(SketchCommands.NEW_SKETCH))
            val reach = DatumReach.of(session)
            val clear = reach.centreOf(DatumGeometry.Plane(frame)) - (frame.x + frame.y) * (reach.half * CLEAR)
            val camera = Camera(clear, VIEW_DISTANCE, 0.0, 0.0).facing(frame.z)
            val aim = Aim(session.scene, Picking(session.scene), camera, size, 8f)
            val place = placeAt(aim, Offset(size.first / 2f, size.second / 2f), Datums(shownDatums(session), reach)) {
                session.view.reaches(it)
            }
            assertEquals(SketchPlace.OnDatum(plane), place, "a click on $datum takes it")
            session.newSketchAt(checkNotNull(place))
            assertOn(opened(), plane, frame)
            close()
            // The sketches on it build on it: asked, they go with it (report 652).
            session.delete(plane)
            session.question()?.answers?.single { it.default }?.give?.invoke()
        }
    }

    @Test
    fun aRectangleSketchExtrusionHasAHandleOnEachWallAndDraggingOneChangesTheSketch() {
        val (sketch, extrusion) = sketchedBox(dimensioned = false)
        val walls = handles(extrusion).filter { it.name.startsWith("Line side") }
        assertEquals(4, walls.size, "a wall handle on each side of the rectangle")
        // The right wall, out along +x: the sketch's right line moves out with it.
        val right = walls.single { it.direction == Vec3.X }
        assertTrue(right.drags, right.why ?: "")
        session.dragTo(extrusion, checkNotNull(right.drag(right.length + 5.0)))
        val xs = pointsOf(sketch).map { it.x }
        assertEquals(listOf(0.0, 25.0), xs.distinct().sorted(), "the right side is 5 mm further out")
        assertEquals(25.0 * 10 * 10, volume(extrusion), 1e-6)
    }

    @Test
    fun aWallDraggedKeepsWhatItDoesNotMoveExactlyWhereItWas() {
        val (sketch, extrusion) = sketchedBox(dimensioned = false, height = "10.123456 mm")
        val right = handles(extrusion).single { it.name.startsWith("Line side") && it.direction == Vec3.X }
        session.dragTo(extrusion, checkNotNull(right.drag(right.length + 5.0)))
        val ys = pointsOf(sketch).map { it.y }.distinct().sorted()
        assertEquals(2, ys.size)
        assertEquals(10.123456, ys[1], 1e-12, "the height is not rounded by moving a side")
    }

    @Test
    fun aSketchOnAFaceOpensWithItsXAxisToTheRight() {
        val face = topFaces().first { it.body == "F1" }
        session.view.select(Selection.Faces(listOf(face)))
        assertTrue(workspace.runCommand(SketchCommands.SKETCH_ON))
        val frame = checkNotNull(session.evaluation.sketches[opened()]).frame
        assertEquals(frame.x, session.view.turningRight)
        val turned = session.view.camera.turnedTo(frame.z, frame.x)
        assertEquals(0.0, turned.right.distanceTo(frame.x), 1e-9, "its x axis to the right of the screen")
    }

    @Test
    fun aWallADimensionPlacesDragsThatDimension() {
        val (sketch, extrusion) = sketchedBox(dimensioned = true)
        val right = handles(extrusion).single { it.name.startsWith("Line side") && it.direction == Vec3.X }
        assertEquals(20.0, right.length, 1e-9, "the wall shows the width it is placed by")
        session.dragTo(extrusion, checkNotNull(right.drag(27.0)))
        val width = definitionOf(sketch).constraints.filterIsInstance<SketchConstraint.HorizontalDistance>().single()
        assertEquals("27 mm", width.value, "the width dimension is what the drag set")
        assertEquals(27.0 * 10 * 10, volume(extrusion), 1e-6)
    }

    @Test
    fun aCircleWallDragsItsRadiusFreeOrHeldByADimension() {
        listOf(false, true).forEach { dimensioned ->
            val (sketch, extrusion) = sketchedDisc(dimensioned)
            val round = handles(extrusion).single { it.name.startsWith("Circle side") }
            assertEquals(5.0, round.length, 1e-9)
            session.dragTo(extrusion, checkNotNull(round.drag(8.0)))
            val radius = if (dimensioned) {
                definitionOf(sketch).constraints.filterIsInstance<SketchConstraint.Radius>().single().value
            } else {
                (definitionOf(sketch).curves.single() as SketchCurve.Circle).radius.toString()
            }
            assertEquals(if (dimensioned) "8 mm" else "8.0", radius)
            assertEquals(PI * 64 * 10, volume(extrusion), 1e-6)
        }
    }

    @Test
    fun aWallItsConstraintsHoldSaysSoAndTheStartMovesTheSketch() {
        val (sketch, extrusion) = sketchedBox(dimensioned = true)
        // The left wall runs through the origin, held there.
        val left = handles(extrusion).single { it.name.startsWith("Line side") && it.direction == -Vec3.X }
        assertTrue(!left.drags && left.why != null, "a held wall says why it does not drag")
        val start = handles(extrusion).single { it.name == HandleName.START }
        assertTrue(start.drags, start.why ?: "")
        session.dragTo(extrusion, checkNotNull(start.drag(start.length + 3.0)))
        assertEquals("-203 mm", definitionOf(sketch).origin[2], "the sketch moves 3 mm down its normal")
        assertEquals(20.0 * 10 * 13, volume(extrusion), 1e-6, "its end stays where it was")
    }

    @Test
    fun aPickedWallShowsTheHandleThatMovesIt() {
        val (_, extrusion) = sketchedBox(dimensioned = true)
        val wall = session.scene.faces.single { face ->
            face.body == extrusion.value && (face.face.surface as? Plane)?.let { outward(face, it) } == Vec3.X
        }
        session.view.select(Selection.Faces(listOf(wall)))
        val shown = checkNotNull(handlesShown(session)).second
        assertTrue(shown.any { it.name.startsWith("Line side") && it.drags }, "the picked wall's handle is shown")
    }

    @Test
    fun aSketchExtrusionShowsItsSketchsSizesAndItsDistanceEachSetWhereItIsDefined() {
        val (sketch, extrusion) = sketchedBox(dimensioned = true)
        val sizes = checkNotNull(session.sweptSketchSizes(session.part.feature(extrusion), session.view.camera, 800 to 600))
        val width = sizes.single { it.first.expression == "20 mm" && !it.first.measured }
        val distance = sizes.single { it.first.label == SizeField.DISTANCE.label }
        val (_, free) = sketchedBox(dimensioned = false)
        val freeSizes = checkNotNull(session.sweptSketchSizes(session.part.feature(free), session.view.camera, 800 to 600))
        assertTrue(freeSizes.any { it.first.measured }, "what a sketch measures, where nothing holds it, shows too")
        width.second("25 mm")
        assertEquals("25 mm", definitionOf(sketch).constraints.filterIsInstance<SketchConstraint.HorizontalDistance>().single().value)
        distance.second("12 mm")
        assertEquals("12 mm", (session.part.feature(extrusion).definition as ExtrudeFeature).distance)
        assertEquals(25.0 * 10 * 12, volume(extrusion), 1e-6)
    }

    @Test
    fun everyLinkIsCutAndMadeAgainFromTheMenu() {
        val (sketch, extrusion) = sketchedBox(dimensioned = true)
        val face = topFaces().first { it.body == "F1" }
        session.view.select(Selection.Faces(listOf(face)))
        assertTrue(workspace.runCommand(SketchCommands.SKETCH_ON))
        val onFace = opened()
        close()
        session.add("plane", ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "50 mm"))))
        val plane = (session.view.selection as Selection.Feature).id
        session.view.select(Selection.Feature(plane))
        assertTrue(workspace.runCommand(SketchCommands.SKETCH_ON))
        val onPlane = opened()
        close()
        listOf(extrusion, onFace, onPlane).forEach { feature ->
            val linked = session.part.linksOf(feature)
            assertTrue(linked.isNotEmpty())
            assertTrue(session.isLinked(feature), "its row shows it is linked")
            session.view.select(Selection.Feature(feature))
            assertTrue(Commands.UNLINK in offered(), "the menu offers Unlink for ${session.nameOf(feature)}")
            assertTrue(workspace.runCommand(Commands.UNLINK))
            assertEquals(emptyList(), session.part.linksOf(feature), "unlinked")
            assertTrue(Commands.RELINK in offered(), "the menu offers Link again")
            assertTrue(workspace.runCommand(Commands.RELINK))
            assertEquals(linked, session.part.linksOf(feature), "linked again")
        }
        assertIs<Link.Sketch>(session.part.linksOf(extrusion).single())
        assertEquals(sketch, (session.part.linksOf(extrusion).single() as Link.Sketch).sketch)
    }

    private fun assertLinkedTo(sketch: FeatureId, face: FaceKey) {
        assertEquals(listOf(Link.Face(linkTo(BodyId(face.body), face.face.name))), session.part.linksOf(sketch), "linked to the face")
        val frame = checkNotNull(session.evaluation.sketches[sketch]).frame
        val plane = face.face.surface as Plane
        assertEquals(1.0, frame.z dot outward(face, plane), 1e-9, "facing out of the face")
        assertEquals(0.0, (frame.origin - plane.frame.origin) dot plane.frame.z, 1e-9, "in the face's plane")
    }

    private fun assertOn(sketch: FeatureId, plane: FeatureId, frame: dittocad.kernel.math.Frame) {
        assertEquals(listOf<Link>(Link.Plane(plane)), session.part.linksOf(sketch), "linked to the plane")
        assertEquals(frame, checkNotNull(session.evaluation.sketches[sketch]).frame)
    }

    /** The middle of [face]'s corners where it is drawn: a pattern's copy is its source's solid plus its place. */
    private fun centreOf(face: FaceKey): Vec3 {
        val corners = face.face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }
        return face.drawnAt(corners.fold(Vec3.ZERO) { sum, corner -> sum + corner } / corners.size.toDouble())
    }

    private fun lookingDownAt(point: Vec3) =
        Aim(session.scene, Picking(session.scene), Camera(point, VIEW_DISTANCE, -PI / 2, PI / 2), size, 8f)

    private fun placeAt(aim: Aim, pixel: Offset) =
        placeAt(aim, pixel, Datums(shownDatums(session), DatumReach.of(session))) { session.view.reaches(it) }

    private fun handles(feature: FeatureId) = handlesOf(
        session.part.feature(feature),
        session.evaluation.parameters.inScope,
        session.evaluation.sketches,
        session.view.camera.right,
        session.sweptBy(feature),
    ) { sketchOf(session, it) }

    private fun definitionOf(sketch: FeatureId) = (session.part.feature(sketch).definition as SketchFeature).sketch

    private fun pointsOf(sketch: FeatureId) = checkNotNull(session.evaluation.sketches[sketch]).geometry.points.filterKeys {
        it !=
            SketchPointId.ORIGIN
    }.values

    private fun volume(feature: FeatureId) =
        dittocad.kernel.check.MassProperties.of(checkNotNull(session.evaluation.solids[BodyId(feature.value)])).volume

    /** A 20 by 10 mm rectangle from the origin, far from the model, its width a dimension where [dimensioned], extruded 10 mm. */
    private fun sketchedBox(dimensioned: Boolean, height: String = "10 mm"): Pair<FeatureId, FeatureId> {
        val tall = height.removeSuffix(" mm").toDouble()
        val corners = listOf(0.0 to 0.0, 20.0 to 0.0, 20.0 to tall, 0.0 to tall)
        val ids = listOf(SketchPointId.ORIGIN) + (2..4).map { SketchPointId("P$it") }
        val lines = (0..3).map { SketchCurve.Line(SketchCurveId("C${it + 5}"), ids[it], ids[(it + 1) % 4]) }
        val constraints = listOf(
            SketchConstraint.Horizontal(lines[0].id),
            SketchConstraint.Vertical(lines[1].id),
            SketchConstraint.Horizontal(lines[2].id),
            SketchConstraint.Vertical(lines[3].id),
            SketchConstraint.VerticalDistance(ids[0], ids[3], height),
        ) + if (dimensioned) listOf(SketchConstraint.HorizontalDistance(ids[0], ids[1], "20 mm")) else emptyList()
        val definition = SketchDefinition(
            SketchPlane.XY,
            listOf("0 mm", "0 mm", "-200 mm"),
            points = corners.drop(1).mapIndexed { i, (x, y) -> SketchPoint(ids[i + 1], x, y) },
            curves = lines,
            constraints = constraints,
            nextId = 9,
        )
        return sketchedExtrusion(definition)
    }

    /** A circle of radius 5 mm about the origin, held there, its radius a dimension where [dimensioned], extruded 10 mm. */
    private fun sketchedDisc(dimensioned: Boolean): Pair<FeatureId, FeatureId> {
        val circle = SketchCurve.Circle(SketchCurveId("C1"), SketchPointId.ORIGIN, 5.0)
        val definition = SketchDefinition(
            SketchPlane.XY,
            listOf("0 mm", "-200 mm", "-200 mm"),
            curves = listOf(circle),
            constraints = if (dimensioned) listOf(SketchConstraint.Radius(circle.id, "5 mm")) else emptyList(),
            nextId = 2,
        )
        return sketchedExtrusion(definition)
    }

    private fun sketchedExtrusion(definition: SketchDefinition): Pair<FeatureId, FeatureId> {
        val (withSketch, sketch) = session.part.adding("profile", SketchFeature(definition))
        val (withExtrusion, extrusion) = withSketch.adding(
            "extrusion",
            ExtrudeFeature(ProfileDefinition.Sketched(sketch), "10 mm"),
        )
        session.change(withExtrusion)
        return sketch to extrusion
    }

    private companion object {
        const val VIEW_DISTANCE = 400.0

        // How far out on its sheet, as a share of its half, a construction plane is clicked: clear of the model.
        const val CLEAR = 0.8

        /**
         * Volumes of every kind, apart: an extrusion of a rectangle, a code volume, an extrusion of a sketch, a
         * revolution, a mirror of the first and a pattern of the code volume.
         */
        fun model(): Part {
            val ring = SketchDefinition(
                SketchPlane.XZ,
                listOf("0 mm", "100 mm", "0 mm"),
                points = listOf(
                    SketchPoint(SketchPointId("P1"), 5.0, 0.0),
                    SketchPoint(SketchPointId("P2"), 15.0, 0.0),
                    SketchPoint(SketchPointId("P3"), 15.0, 10.0),
                    SketchPoint(SketchPointId("P4"), 5.0, 10.0),
                ),
                curves = (1..4).map {
                    SketchCurve.Line(SketchCurveId("C${it + 4}"), SketchPointId("P$it"), SketchPointId("P${it % 4 + 1}"))
                },
                nextId = 9,
            )
            val square = ring.copy(plane = SketchPlane.XY, origin = listOf("100 mm", "0 mm", "0 mm"))
            val (withPlate, plate) = Part().adding(
                "plate",
                ExtrudeFeature(ProfileDefinition.Rectangle("30 mm", "20 mm"), "10 mm"),
            )
            val (withBlock, block) = withPlate.adding(
                "block",
                CodeFeature("val block by volume(box(20.mm, 20.mm, 10.mm).move(50.mm, 0.mm, 0.mm))\n"),
            )
            val (withSquare, squareSketch) = withBlock.adding("square", SketchFeature(square))
            val (withRing, ringSketch) = withSquare.adding("ring sketch", SketchFeature(ring))
            return withRing
                .adding("square extrusion", ExtrudeFeature(ProfileDefinition.Sketched(squareSketch), "10 mm")).first
                .adding("ring", RevolveFeature(ProfileDefinition.Sketched(ringSketch))).first
                .adding(
                    "mirrored",
                    MirrorFeature(plate, PlaneReference.Principal(SketchPlane.YZ, listOf("-10 mm", "0 mm", "0 mm"))),
                ).first
                .adding("copies", PatternFeature(block, Placement.Along(dittocad.model.document.Axis.Y, "40 mm"), "2")).first
        }
    }
}

/** [this] camera turned to look along -[normal], from the side [normal] points to. */
private fun Camera.facing(normal: Vec3): Camera =
    copy(yaw = kotlin.math.atan2(normal.y, normal.x), pitch = kotlin.math.asin(normal.z.coerceIn(-1.0, 1.0)))
