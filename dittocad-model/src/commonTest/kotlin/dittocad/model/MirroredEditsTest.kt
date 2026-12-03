package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Prisms
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.LaidOut
import dittocad.model.evaluation.laidOutView
import dittocad.model.evaluation.lineOfEdge
import dittocad.model.evaluation.profiles
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * An edit of a mirror image, which stands as its source's solid under a reflection, makes the mirror image of the same
 * edit made on the source: the same volume, faces, edges and corners, its middle reflected. Faces are named, and edges
 * found by the faces they join, on the solid where it stands; what is read off a face is read as the image has it laid
 * out. Nothing of the image is laid out to edit it, but a sketch's face read off it.
 */
class MirroredEditsTest {
    /** A 10 × 20 × 30 mm block (F1) with its corner at (5, 0, 0), and its mirror image in the YZ plane (F2) where [mirrored]. */
    private fun block(mirrored: Boolean): Part = Part().adding(
        "block",
        ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "20 mm"), "30 mm", origin = listOf("5 mm", "0 mm", "0 mm")),
    ).let { (part, block) -> if (mirrored) part.adding("image", MirrorFeature(block)).first else part }

    private val source = Evaluator().evaluate(block(mirrored = false)).bodies.getValue(BODY).laidOut()

    /** The block's face whose outward normal runs along [out], named as the source has it. */
    private fun faceAlong(out: Vec3): String = source.faces.first { face ->
        val plane = face.surface as? Plane ?: return@first false
        (if (face.forward) plane.frame.z else -plane.frame.z).distanceTo(out) < NEAR
    }.name.value

    private fun reflected(at: Vec3) = Vec3(-at.x, at.y, at.z)

    private fun Line.off(point: Vec3) = ((point - origin) cross direction).length

    private class Made(val body: Body, val laidOut: Long, val evaluation: Evaluation)

    private fun made(part: Part, body: BodyId): Made {
        val before = LaidOut.count
        val evaluation = Evaluator().evaluate(part)
        val laidOut = LaidOut.count - before
        assertEquals(emptyList(), evaluation.problems)
        val laid = evaluation.bodies.getValue(body).laidOut()
        assertEquals(emptyList(), BodyCheck.findings(laid), "$body sound")
        return Made(laid, laidOut, evaluation)
    }

    /**
     * [edit] made on the source and on the image, given how a face is named on each and how a point or a way written in
     * the part is reflected for the image: the image's result is the source's reflected. [laid] volumes laid out for it.
     */
    private fun check(what: String, laid: Long = 0L, edit: (name: (String) -> String, side: (Vec3) -> Vec3) -> FeatureDefinition) {
        val onSource = made(block(mirrored = false).adding("edit", edit({ it }, { it })).first, BODY)
        val onImage = made(block(mirrored = true).adding("edit", edit({ "${IMAGE.value}.$it" }, ::reflected)).first, BodyId.of(IMAGE))
        assertEquals(laid, onImage.laidOut, "$what: volumes laid out")
        val (a, b) = onSource.body to onImage.body
        assertEquals(a.faces.size, b.faces.size, "$what: faces")
        assertEquals(a.edges.size, b.edges.size, "$what: edges")
        assertEquals(a.vertices.size, b.vertices.size, "$what: corners")
        val (massA, massB) = MassProperties.of(a) to MassProperties.of(b)
        assertTrue(abs(massA.volume - massB.volume) < NEAR * massA.volume, "$what: volume ${massA.volume} and ${massB.volume}")
        assertTrue(
            reflected(massA.centroid).distanceTo(massB.centroid) < NEAR,
            "$what: middle ${massA.centroid} reflected, ${massB.centroid}",
        )
    }

    @Test
    fun aFaceMovedOnTheImageMovesOut() = check("face move") { name, _ -> FaceMoveFeature(FaceReference(name(faceAlong(Vec3.X))), "2 mm") }

    @Test
    fun aFaceCarriedByALocationOnTheImageGoesWhereItIsWritten() = check("face location") { name, side ->
        val by = side(Vec3(1.5, -0.5, 0.75))
        val face = FaceReference(name(faceAlong(Vec3.X)))
        FaceMoveFeature(face, "0 mm", locations = listOf(FaceLocation(face, listOf(by.x, by.y, by.z).map { "$it mm" })))
    }

    @Test
    fun aCutThroughTheImageCutsWhereItIsDrawn() = check("cut through") { _, side ->
        // A 2 by 3 mm hole, its corner at (8, 4) on the source; on the image, where that hole is reflected to.
        val corner = side(Vec3(8.0, 4.0, -5.0)) - side(Vec3.ZERO) + if (side(Vec3.X).x < 0.0) Vec3(-2.0, 0.0, 0.0) else Vec3.ZERO
        ExtrudeFeature(
            ProfileDefinition.Rectangle("2 mm", "3 mm"),
            "40 mm",
            origin = listOf(corner.x, corner.y, corner.z).map { "$it mm" },
            operation = Operation.Cut(TargetScope(TargetMode.INFERRED)),
        )
    }

    @Test
    fun anEdgeOfTheImageRoundedIsFoundByTheFacesItJoins() = check("fillet") { name, _ ->
        BlendFeature(listOf(EdgeReference(FaceReference(name(faceAlong(Vec3.X))), FaceReference(name(faceAlong(Vec3.Y))))), "2 mm")
    }

    @Test
    fun threeEdgesOfTheImageMeetingAtACornerAreRoundedAsAChain() = check("fillet chain") { name, _ ->
        val (x, y, z) = listOf(Vec3.X, Vec3.Y, Vec3.Z).map { FaceReference(name(faceAlong(it))) }
        BlendFeature(listOf(EdgeReference(x, y), EdgeReference(x, z), EdgeReference(y, z)), "2 mm")
    }

    @Test
    fun aFaceOfTheImageExtrudedGrowsOutOfIt() = check("face extruded", laid = 1L) { name, _ ->
        val face = name(faceAlong(Vec3.X))
        val body = if (face.startsWith("${IMAGE.value}.")) BodyId.of(IMAGE) else BODY
        ExtrudeFeature(ProfileDefinition.Face(FaceLink(body, face)), "4 mm", operation = Operation.Add())
    }

    @Test
    fun aFaceOfTheImageExtrudedAsABodyStandsAsTheImageDoesAndSweepsItsOutlineInThePart() {
        val face = "${IMAGE.value}.${faceAlong(Vec3.X)}"
        val extrusion = ExtrudeFeature(ProfileDefinition.Face(FaceLink(BodyId.of(IMAGE), face)), "4 mm")
        val (extruded, id) = block(mirrored = true).adding("pad", extrusion)
        val made = made(extruded, BodyId.of(id))
        assertEquals(0L, made.laidOut, "volumes laid out")
        assertTrue(made.evaluation.bodies.getValue(BodyId.of(id)).reflects, "under the image's reflection")
        val mass = MassProperties.of(made.body)
        assertTrue(abs(mass.volume - 20.0 * 30.0 * 4.0) < NEAR, "volume ${mass.volume}")
        assertTrue(mass.centroid.distanceTo(Vec3(-17.0, 10.0, 15.0)) < NEAR, "out of the image's face: ${mass.centroid}")
        // The outline it swept, as unlinking keeps it, sweeps the same volume where it is in the part.
        val swept = assertNotNull((made.evaluation.outcomes.getValue(id) as FeatureOutcome.Done).swept)
        val (frame, profiles) = swept.profiles()
        assertTrue(frame.z.distanceTo(-Vec3.X) < NEAR, "facing out of the image: ${frame.z}")
        val again = MassProperties.of(Prisms.of(frame, profiles.single(), 4.0, "again").orThrow())
        assertTrue(
            abs(again.volume - mass.volume) < NEAR && again.centroid.distanceTo(mass.centroid) < NEAR,
            "swept again: ${again.centroid}",
        )
    }

    @Test
    fun aSketchOnAFaceOfTheImageHasTheFrameOfTheFaceLaidOut() {
        val face = "${IMAGE.value}.${faceAlong(Vec3.X)}"
        val (sketched, sketch) = block(mirrored = true).adding("sketch", SketchFeature(SketchDefinition(face = FaceReference(face))))
        val evaluation = Evaluator().evaluate(sketched)
        assertEquals(emptyList(), evaluation.problems)
        val frame = evaluation.sketches.getValue(sketch).frame
        val plane = assertNotNull(evaluation.bodies.getValue(BodyId.of(IMAGE)).laidOut().faceNamed(FaceName(face))?.surface as? Plane).frame
        assertTrue(frame.z.distanceTo(plane.z) < NEAR && frame.x.distanceTo(plane.x) < NEAR, "frame $frame, the face laid out $plane")
        assertTrue(abs((frame.origin - plane.origin) dot plane.z) < NEAR, "in the face's plane")
        assertTrue(frame.z.distanceTo(-Vec3.X) < NEAR, "facing out of the image")
    }

    @Test
    fun anEdgeOfTheImageIsTheSourcesReflected() {
        val evaluation = Evaluator().evaluate(block(mirrored = true))
        val (x, y) = listOf(Vec3.X, Vec3.Y).map(::faceAlong)
        val bodies = evaluation.bodies.laidOutView()
        val before = LaidOut.count
        val onImage =
            assertNotNull(lineOfEdge(EdgeReference(FaceReference("${IMAGE.value}.$x"), FaceReference("${IMAGE.value}.$y")), bodies))
        val onSource = assertNotNull(lineOfEdge(EdgeReference(FaceReference(x), FaceReference(y)), bodies))
        assertEquals(before, LaidOut.count, "volumes laid out reading the edges")
        val laid = evaluation.bodies.getValue(BodyId.of(IMAGE)).laidOut()
        val edge = laid.edges.single { e ->
            laid.facesOn(e).map { it.name.value }.toSet() == setOf("${IMAGE.value}.$x", "${IMAGE.value}.$y")
        }
        assertTrue(onImage.off(edge.startVertex.position) < NEAR && onImage.off(edge.endVertex.position) < NEAR, "on the edge laid out")
        assertTrue(onImage.off(reflected(onSource.origin)) < NEAR, "the source's edge reflected")
        assertTrue((onImage.direction cross reflected(onSource.direction)).length < NEAR, "along the source's edge reflected")
    }

    private companion object {
        val BODY = BodyId("F1")
        val IMAGE = FeatureId("F2")
        const val NEAR = 1e-9
    }
}
