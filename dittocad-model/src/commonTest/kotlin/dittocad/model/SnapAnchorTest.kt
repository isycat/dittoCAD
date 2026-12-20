package dittocad.model

import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import dittocad.model.document.snapLinksOf
import dittocad.model.document.unlinkingSnap
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.cornerAt
import dittocad.model.evaluation.edgePointAt
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.planePointAt
import dittocad.model.evaluation.point
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Regression case 289: the places a snap links to last, found again where the edits took them. */
class SnapAnchorTest {
    private val block = FeatureId("F1")
    private val body = BodyId("F1")

    /** A 40 × 30 block, [height] tall, standing at [x]. */
    private fun part(height: String = "10 mm", x: String = "0 mm"): Part = Part()
        .adding(
            "block",
            ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), height, origin = listOf(x, "0 mm", "0 mm")),
        ).first

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part)

    private fun top(evaluation: Evaluation) = evaluation.bodies.getValue(body).bounds.max

    private fun assertNear(expected: Vec3, actual: Vec3?, what: String) {
        assertNotNull(actual, what)
        assertTrue((expected - actual).length <= 1e-9, "$what: expected $expected, got $actual")
    }

    @Test
    fun aCornerIsFoundAgainWhereTheEditTookIt() {
        val before = evaluate(part())
        val corner = assertNotNull(cornerAt(Part().id, body, top(before), before.solids), "the top corner")
        assertEquals(3, corner.faces.size, "a block's corner is where three faces meet")
        assertNear(Vec3(top(before).x + 5.0, top(before).y, 12.0), corner.point(evaluate(part("12 mm", "5 mm")).solids), "moved and taller")
    }

    @Test
    fun aCornerACutTookAwayIsWhereItsFacesStillMeet() {
        val corner = top(evaluate(part()))
        val cut = part().adding(
            "hole",
            ExtrudeFeature(
                ProfileDefinition.Circle("4 mm"),
                "-20 mm",
                origin = listOf("${corner.x} mm", "${corner.y} mm", "${corner.z + 5.0} mm"),
                operation = Operation.Cut(),
            ),
        ).first
        val evaluation = evaluate(cut)
        val anchor = assertNotNull(cornerAt(cut.id, body, corner, evaluation.solids), "the corner, cut away")
        assertNear(corner, anchor.point(evaluation.solids), "where its three faces' planes meet")
        assertNear(
            Vec3(corner.x, corner.y, 14.0),
            anchor.point(
                evaluate(
                    cut.updating(block) {
                        part("14 mm").feature(block)
                    },
                ).solids,
            ),
            "lower",
        )
    }

    @Test
    fun anEdgePointKeepsItsShareOfTheEdge() {
        val before = evaluate(part())
        val max = top(before)
        val min = before.bodies.getValue(body).bounds.min
        val middle = Vec3((min.x + max.x) / 2, max.y, max.z)
        val edge = assertNotNull(edgePointAt(Part().id, body, middle, 1e-6, before.solids), "the middle of a top edge")
        assertTrue(abs(edge.along - 0.5) <= 1e-9, "half way along: ${edge.along}")
        assertNear(Vec3(middle.x, middle.y, 12.0), edge.point(evaluate(part("12 mm")).solids), "on the edge raised with the top")
        assertNull(edgePointAt(Part().id, body, Vec3(middle.x, middle.y - 5.0, max.z), 1e-6, before.solids), "no edge there")
    }

    @Test
    fun aFacePointRidesItsFace() {
        val before = evaluate(part())
        val max = top(before)
        val point = Vec3(max.x - 10.0, max.y - 10.0, max.z)
        val face = before.solids.getValue(body).faces.first { f ->
            abs(f.normalAt(point).z - 1.0) <= 1e-12 &&
                abs(f.surface.signedDistance(point)) <= 1e-9
        }
        val anchor = assertNotNull(facePointAt(Part().id, body, face, point, before.solids), "the top face")
        assertNear(Vec3(point.x, point.y, 15.0), anchor.point(evaluate(part("15 mm")).solids), "on the top, now higher")
        assertNull(anchor.point(evaluate(Part()).solids), "it waits while the face is not there")
    }

    @Test
    fun aPlanePointNeverMoves() {
        val anchor = planePointAt(Part().id, SketchPlane.XY, Vec3(3.0, 4.0, 0.0))
        assertNear(Vec3(3.0, 4.0, 0.0), anchor.point(emptyMap()), "where it was put")
    }

    @Test
    fun linksAreSavedMadeAgainAndRemoved() {
        val part = part()
        val before = evaluate(part)
        val corner = assertNotNull(cornerAt(part.id, body, top(before), before.solids))
        val x = SnapLink(SnappedHandle(part.id, HandleOwner.Feature(block), listOf("origin x")), corner)
        val all = SnapLink(SnappedHandle(part.id, HandleOwner.Feature(block), listOf("origin x", "origin y", "origin z")), corner)
        val linked = Document.of(part).linkingSnap(x)
        assertEquals(listOf(x), linked.snapLinksOf(part.id, HandleOwner.Feature(block)))
        assertEquals(listOf(all), linked.linkingSnap(all).snapLinks, "a link of the same numbers takes the old one's place")
        val read = DocumentFormat.decode(DocumentFormat.encode(linked))
        assertEquals(linked.snapLinks, read.snapLinks, "a link is saved and read back")
        assertEquals(emptyList(), read.unlinkingSnap(x).snapLinks)
        assertTrue(Anchor.Corner::class.isInstance(read.snapLinks.single().to))
    }
}
