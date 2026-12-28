package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.numbers
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.ConstructionPick
import dittocad.model.document.Document
import dittocad.model.document.DraftFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Operation
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RotationAxis
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.LaidOut
import dittocad.model.evaluation.RawPlacing
import dittocad.model.evaluation.Volume
import dittocad.model.evaluation.cornerAt
import dittocad.model.evaluation.edgePointAt
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.laidOutView
import dittocad.model.evaluation.lineOfEdge
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.middleMadeBy
import dittocad.model.evaluation.ownAxisOf
import dittocad.model.evaluation.point
import dittocad.model.evaluation.pointAtCentroid
import dittocad.model.exchange.StepDocuments
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * An edit of a file's solid placed in its part, turned and moved, is worked where the solid stands: no placed volume is
 * laid out for it, what it makes keeps the placing, and it is the same solid, by names, counts and volume, as the same
 * edit makes of the solid where the file has it, its inputs carried there.
 */
@OptIn(RawPlacing::class)
class PlacedEditsStandTest {
    private val step: String = StepExport.write(
        "block",
        listOf(StepSolid("block", Solids.box(Vec3(10.0, 8.0, 6.0), "b", Frame.WORLD).orThrow())),
        "",
    )

    // Turned about a tilted axis, and moved.
    private val tilted = Transform.translation(Vec3(30.0, 5.0, -2.0)) after Transform.rotation(Vec3(1.0, 2.0, 3.0).normalized(), 0.7)

    // Turned a quarter about Z, and moved: inputs drawn on the part's principal planes carry to principal planes.
    private val quarter = Transform.translation(Vec3(40.0, 20.0, 3.0)) after Transform.rotation(Vec3.Z, PI / 2)

    private val read = StepDocuments.read(step, "block.step", asDocument = false).document

    /** The file's solid placed by [placing] in its part, with [edit] made after it. */
    private fun placed(placing: Transform, edit: (Document) -> FeatureDefinition): Document {
        val part = read.parts.single()
        val placed = part.copy(
            features = part.features.map { feature ->
                (feature.definition as? ImportedFeature)?.let { feature.copy(definition = it.copy(placing = placing.numbers())) } ?: feature
            },
        )
        val document = read.copy(parts = listOf(placed))
        return document.copy(parts = listOf(placed.adding("edit", edit(document)).first))
    }

    private val unedited = Evaluator().evaluate(read, read.parts.single().id).bodies.values.single().solid

    /** The file's solid's face whose outward normal, where the file has it, runs along [out]. */
    private fun faceAlong(out: Vec3): FaceReference = unedited.faces.first { face ->
        val plane = face.surface as? Plane ?: return@first false
        (if (face.forward) plane.frame.z else -plane.frame.z).distanceTo(out) < 1e-9
    }.let { FaceReference(it.name.value) }

    private class Edited(val volume: Volume, val laidOut: Long, val evaluation: Evaluation)

    private fun edited(document: Document): Edited {
        val evaluator = Evaluator()
        val before = LaidOut.count
        val evaluation = evaluator.evaluate(document, document.parts.single().id)
        val laidOut = LaidOut.count - before
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        return Edited(evaluation.bodies.values.single(), laidOut, evaluation)
    }

    private fun assertSameSolid(expected: Body, actual: Body, what: String) {
        assertEquals(expected.faces.map { it.name.value }.sorted(), actual.faces.map { it.name.value }.sorted(), "$what: face names")
        assertEquals(expected.faces.size, actual.faces.size, "$what: faces")
        assertEquals(expected.edges.size, actual.edges.size, "$what: edges")
        assertEquals(expected.vertices.size, actual.vertices.size, "$what: vertices")
        assertTrue(abs(expected.properties.volume - actual.properties.volume) < 1e-6, "$what: volume")
    }

    /** [edit] made on the solid placed by [placing] and where the file has it, each given the placing it is made under. */
    private fun check(what: String, placing: Transform, edit: (Transform) -> FeatureDefinition) {
        val atPlace = edited(placed(placing) { edit(placing) })
        val atFile = edited(placed(Transform.IDENTITY) { edit(Transform.IDENTITY) })
        assertEquals(0L, atPlace.laidOut, "$what: placed volumes laid out")
        assertEquals(placing, atPlace.volume.own, "$what: what it makes keeps the placing")
        assertSameSolid(atFile.volume.solid, atPlace.volume.solid, what)
    }

    @Test
    fun movingAFaceLaysNothingOut() = check("face move", tilted) { FaceMoveFeature(faceAlong(Vec3.X), "2 mm") }

    @Test
    fun cuttingInAFaceLaysNothingOut() = check("face move in", tilted) { FaceMoveFeature(faceAlong(Vec3.Y), "-2 mm") }

    @Test
    fun hollowingLaysNothingOut() = check("shell", tilted) { ShellFeature("1 mm", open = listOf(faceAlong(Vec3.Z))) }

    @Test
    fun aFaceCarriedByALocationIsCarriedWhereTheSolidStands() = check("face location", tilted) { placing ->
        // Written in the part; where the file has the solid, the same move carried back by the placing.
        val along = Vec3(1.5, -0.5, 0.75)
        val by = if (placing == Transform.IDENTITY) tilted.inverse().direction(along) else along
        FaceMoveFeature(
            faceAlong(Vec3.X),
            "0 mm",
            locations = listOf(FaceLocation(faceAlong(Vec3.X), listOf(by.x, by.y, by.z).map { "$it mm" })),
        )
    }

    @Test
    fun aDraftTakesItsNeutralPlaneWhereTheSolidStands() = check("draft", quarter) { placing ->
        // The neutral plane through the placed solid's base: where the file has it, through its own.
        val origin = placing.point(Vec3.ZERO)
        DraftFeature(
            listOf(faceAlong(Vec3.X)),
            "3 deg",
            PlaneReference.Principal(SketchPlane.XY, listOf(origin.x, origin.y, origin.z).map { "$it mm" }),
        )
    }

    @Test
    fun aCutCarriesItsToolWhereTheSolidStands() = check("cut", quarter) { placing ->
        // A 2 by 3 mm hole through the block, drawn on the part's XY plane round where the file's (4, 2) lies.
        val corner = placing.point(Vec3(4.0, 2.0, -5.0)) - (if (placing == Transform.IDENTITY) Vec3.ZERO else Vec3(3.0, 0.0, 0.0))
        val (width, height) = if (placing == Transform.IDENTITY) "2 mm" to "3 mm" else "3 mm" to "2 mm"
        ExtrudeFeature(
            ProfileDefinition.Rectangle(width, height),
            "20 mm",
            origin = listOf(corner.x, corner.y, corner.z).map { "$it mm" },
            operation = Operation.Cut(TargetScope(TargetMode.INFERRED)),
        )
    }

    @Test
    fun anEditFollowsThePlacingWhenItChanges() {
        val evaluator = Evaluator()
        val edit = { _: Document -> FaceMoveFeature(faceAlong(Vec3.X), "2 mm") }
        val first = placed(tilted, edit)
        val moved = placed(quarter, edit)
        evaluator.evaluate(first, first.parts.single().id)
        val after = evaluator.evaluate(moved, moved.parts.single().id).bodies.values.single()
        assertEquals(quarter, after.own, "the edit's result is carried by the placing as it is now")
    }

    /** A corner, a point on an edge and a point on a face picked on a placed, turned solid, found again where it is drawn. */
    @Test
    fun anchorsOnAPlacedSolidAreFoundWhereItIsDrawn() {
        val document = placed(tilted) { ShellFeature("1 mm", open = listOf(faceAlong(Vec3.Z))) }
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        val (id, volume) = evaluation.bodies.entries.single()
        val bodies = evaluation.bodies.laidOutView()
        val part = document.parts.single().id
        val solid = volume.solid
        val before = LaidOut.count
        val corner = tilted.point(solid.vertices.first().position)
        val atCorner = assertNotNull(cornerAt(part, id, corner, bodies), "a corner of the placed solid")
        assertEquals(listOf(corner.x, corner.y, corner.z), atCorner.near, "the corner keeps the point it was handed")
        assertTrue(assertNotNull(atCorner.point(bodies)).distanceTo(corner) < 1e-9, "the corner found where it is drawn")
        val edge = solid.edges.first()
        val onEdge = tilted.point(edge.midpoint)
        val alongEdge = assertNotNull(edgePointAt(part, id, onEdge, 1e-6, bodies), "a point on an edge of the placed solid")
        assertTrue(assertNotNull(alongEdge.point(bodies)).distanceTo(onEdge) < 1e-9, "the edge point found where it is drawn")
        val face = solid.faces.first { it.surface is Plane }
        val onFace = tilted.point(face.edges.first().midpoint)
        val atFace = assertNotNull(facePointAt(part, id, face, onFace, bodies), "a point on a face of the placed solid")
        assertTrue(assertNotNull(atFace.point(bodies)).distanceTo(onFace) < 1e-9, "the face point found where it is drawn")
        assertEquals(0L, LaidOut.count - before, "placed volumes laid out finding and reading anchors")
    }

    /**
     * Lines, axes, centroids and middles read off a placed, turned solid by the names its faces carry are read where the
     * solid stands and carried out: the same as off the solid laid out, and nothing laid out to find them.
     */
    @Test
    fun linesAxesAndCentroidsOfAPlacedSolidAreReadWhereItStands() {
        val document = placed(tilted) { ShellFeature("1 mm", open = listOf(faceAlong(Vec3.Z))) }
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        val (id, volume) = evaluation.bodies.entries.single()
        val bodies = evaluation.bodies.laidOutView()
        val (x, y) = faceAlong(Vec3.X) to faceAlong(Vec3.Y)
        val edge = EdgeReference(x, y)
        val own = RotationAxis.OwnAxis(x, 0)
        val centroid = ConstructionPick.Centroid(listOf(linkTo(id, FaceName(x.value)), linkTo(id, FaceName(y.value))))
        val before = LaidOut.count
        val line = assertNotNull(lineOfEdge(edge, bodies), "the edge where two faces meet")
        val axis = assertNotNull(ownAxisOf(own, bodies), "a flat face's own axis")
        val middle = pointAtCentroid(centroid, bodies).at
        val made = assertNotNull(middleMadeBy(id.creator, bodies), "the middle of what made it")
        assertEquals(0L, LaidOut.count - before, "placed volumes laid out reading lines, axes, centroids and middles")
        // The same read off the solid laid out in the part, a plain map that knows no volumes.
        val laid = mapOf(id to volume.laidOut())
        val laidLine = assertNotNull(lineOfEdge(edge, laid))
        assertTrue(laidLine.origin.distanceTo(line.origin) < 1e-9 && laidLine.direction.distanceTo(line.direction) < 1e-9, "edge line")
        val laidAxis = assertNotNull(ownAxisOf(own, laid))
        assertTrue(laidAxis.origin.distanceTo(axis.origin) < 1e-9 && laidAxis.direction.distanceTo(axis.direction) < 1e-9, "own axis")
        assertTrue(pointAtCentroid(centroid, laid).at.distanceTo(middle) < 1e-9, "centroid")
        assertTrue(made.distanceTo(tilted.point(volume.solid.bounds.let { (it.min + it.max) * 0.5 })) < 1e-3, "middle of what made it")
    }

    /**
     * A placing worked out from a file's numbers that is the identity but for the last bits, as most of the RC buggy's are,
     * moves no point further than the file is accurate to: the solid stands where its file has it, with no motion. One
     * that moves it a little more than that keeps its motion.
     */
    @Test
    fun aPlacingThatIsTheIdentityToTheFilesAccuracyIsNone() {
        val noisy = Transform.translation(Vec3(-2.48e-32, 1e-15, 0.0)) after Transform.rotation(Vec3.Z, 1e-16)
        val document = placed(noisy) { ShellFeature("1 mm", open = listOf(faceAlong(Vec3.Z))) }
        val volume = Evaluator().evaluate(document, document.parts.single().id).bodies.values.single()
        assertEquals(null, volume.own, "a placing that is the identity to the file's accuracy carries nothing")
        val shifted = Transform.translation(Vec3(0.5, 0.0, 0.0))
        val moved = placed(shifted) { ShellFeature("1 mm", open = listOf(faceAlong(Vec3.Z))) }
        assertEquals(shifted, Evaluator().evaluate(moved, moved.parts.single().id).bodies.values.single().own, "a real shift kept")
    }
}
