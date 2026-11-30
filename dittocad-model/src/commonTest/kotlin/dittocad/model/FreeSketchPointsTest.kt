package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PathReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SketchPointId
import dittocad.model.document.SnapLink
import dittocad.model.document.SweepFeature
import dittocad.model.document.sketchPointHandle
import dittocad.model.document.sketchWayHandle
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.facingWay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * One sketch, one list of points, curves and constraints (owner, decisions 3 and 4, 2026-11-30): a point is flat, on
 * the sketch's plane, or free, off it at a height; the sketch's constraints hold both, and links hold either to the
 * model, as every link does.
 */
class FreeSketchPointsTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "10 mm"), "10 mm")

    private fun evaluated(document: Document): Evaluation = checkNotNull(
        Evaluator().evaluate(document, document.parts.single().id) {
            false
        },
    )

    private fun Evaluation.at(sketch: FeatureId, point: SketchPointId): Vec3 =
        sketches.getValue(sketch).let { solved -> solved.frame.toWorld(checkNotNull(solved.geometry.at(point))) }

    private fun near(a: Vec3, b: Vec3) = (a - b).length < 1e-6

    @Test
    fun aFreePointSolvedShapeByShapeKeepsItsHeight() {
        // Two flat points and a free one, nothing joining them: each is a shape of its own, solved apart.
        val (one, _) = SketchDefinition().addingPoint(30.0, 0.0)
        val (two, _) = one.addingPoint(30.0, 10.0)
        val (sketch, free) = two.addingPoint(30.0, 0.0, 10.0)
        val solve = checkNotNull(dittocad.model.evaluation.SketchPartSolves().solve(sketch, emptyMap(), null)) { "solved shape by shape" }
        assertEquals(10.0, solve.geometry.heights[free], "off the plane at its height, as solving it whole puts it")
    }

    @Test
    fun aPlaceASketchsFreePointNamesIsWhereThePointIsOffThePlane() {
        val (part, sketch, ends) = post()
        val evaluation = evaluated(Document.of(part))
        val points = dittocad.model.evaluation.SketchPoints.of(evaluation.sketches)
        ends.forEach { point ->
            val at = checkNotNull(points.at(sketch, point))
            assertTrue(near(at, evaluation.at(sketch, point)), "at its height, not on the plane: $at")
        }
    }

    @Test
    fun aWayBetweenTwoPointsAtOnePlaceRunsNowhereAndStopsNothing() {
        val (part, sketch, ends) = post()
        val (foot, _) = ends
        val points = dittocad.model.evaluation.SketchPoints.of(evaluated(Document.of(part)).sketches)
        val between = Anchor.Between(part.id, listOf(Anchor.Sketched(part.id, sketch, foot), Anchor.Sketched(part.id, sketch, foot)))
        assertEquals(null, between.facingWay(emptyMap(), emptyMap(), points), "no way, so not there: a link to it says so")
    }

    /** A block, and a sketch on the ground with a post of two free points, a line between them and its length held. */
    private fun post(): Triple<Part, FeatureId, List<SketchPointId>> {
        val (one, foot) = SketchDefinition().addingPoint(3.0, 2.0, 8.0)
        val (two, head) = one.addingPoint(3.5, 2.5, 20.0)
        val (drawn, line) = two.addingCurve { SketchCurve.Line(it, foot, head) }
        val sketch = drawn.constrained(SketchConstraint.Distance(foot, head, "15 mm"))
        val (part, id) = Part().adding("block", block).first.adding("post", SketchFeature(sketch))
        check(line.value.isNotEmpty())
        return Triple(part, id, listOf(foot, head))
    }

    @Test
    fun aFreePointLinkedToAPlaceAndALineLinkedAlongAWayStandAsTheLinksSay() {
        val (part, sketch, ends) = post()
        val (foot, head) = ends
        val line = (part.feature(sketch).definition as SketchFeature).sketch.curves.single().id
        val links = listOf(
            // The foot at (3, 2, 10), on the block's top; the post along the ground's normal, Z.
            SnapLink(sketchPointHandle(part.id, sketch, foot), Anchor.OnPlane(part.id, SketchPlane.XY, listOf(3.0, 2.0, 10.0))),
            SnapLink(sketchWayHandle(part.id, sketch, line), Anchor.OnPlane(part.id, SketchPlane.XY, listOf(0.0, 0.0, 0.0))),
        )
        val evaluation = evaluated(Document.of(part).copy(snapLinks = links))
        assertEquals(emptyList(), evaluation.problems)
        assertTrue(near(evaluation.at(sketch, foot), Vec3(3.0, 2.0, 10.0)), "held at its place: ${evaluation.at(sketch, foot)}")
        val up = evaluation.at(sketch, head) - evaluation.at(sketch, foot)
        assertTrue(near(up, Vec3(0.0, 0.0, 15.0)) || near(up, Vec3(0.0, 0.0, -15.0)), "15 along Z: $up")
        assertEquals(0, evaluation.sketches.getValue(sketch).freedom.count, "nothing left to move")
    }

    @Test
    fun aFreePointLinkedToACornerFollowsItAsTheBlockGrows() {
        val (part, sketch, ends) = post()
        val foot = ends.first()
        val made = evaluated(Document.of(part))
        val body = made.bodies.getValue(BodyId("F1"))
        val top = body.faces.first { it.name.value == "F1.top" }
        val corner = top.edges.first().startVertex.position
        val faces = body.faces.filter { face -> face.edges.any { it.startVertex.position == corner || it.endVertex.position == corner } }
            .map { FaceLink(BodyId("F1"), it.name.value) }
        val link = SnapLink(sketchPointHandle(part.id, sketch, foot), Anchor.Corner(part.id, faces, listOf(corner.x, corner.y, corner.z)))
        val taller = part.copy(
            features = part.features.map {
                if (it.id.value ==
                    "F1"
                ) {
                    it.copy(definition = block.copy(distance = "16 mm"))
                } else {
                    it
                }
            },
        )
        val evaluation = evaluated(Document.of(taller).copy(snapLinks = listOf(link)))
        assertEquals(emptyList(), evaluation.problems)
        assertTrue(near(evaluation.at(sketch, foot), Vec3(corner.x, corner.y, 16.0)), "up with the top: ${evaluation.at(sketch, foot)}")
    }

    @Test
    fun aConstraintWithinThePlaneOnAFreePointSaysSoByName() {
        val (part, sketch, _) = post()
        val drawn = (part.feature(sketch).definition as SketchFeature).sketch
        val level = drawn.constrained(SketchConstraint.Horizontal(drawn.curves.single().id))
        val evaluation = evaluated(Document.of(part.updating(sketch) { it.copy(definition = SketchFeature(level)) }))
        val said = evaluation.problems.map { it.message.toString() }
        assertTrue(said.any { "constraint #2 holds things on the sketch's plane, and point P1 is off it" in it }, "$said")
    }

    @Test
    fun aLoopWithAPointOffThePlaneBoundsNoRegionAndAFlatOneDoes() {
        fun triangle(height: Double?): SketchDefinition {
            var sketch = SketchDefinition()
            val corners = listOf(Triple(0.0, 0.0, null), Triple(10.0, 0.0, null), Triple(0.0, 10.0, height)).map { (x, y, z) ->
                sketch.addingPoint(x, y, z).also { sketch = it.first }.second
            }
            corners.zip(corners.drop(1) + corners.first()).forEach { (a, b) ->
                sketch = sketch.addingCurve { SketchCurve.Line(it, a, b) }.first
            }
            return sketch
        }
        fun regions(sketch: SketchDefinition): Int {
            val (part, id) = Part().adding("sketch", SketchFeature(sketch))
            return when (val found = evaluated(Document.of(part)).sketches.getValue(id).regions) {
                is Outcome.Done -> found.value.size
                // Its flat lines alone do not close: no region, as an open drawing on the plane has none.
                is Outcome.Failed -> 0
            }
        }
        assertEquals(1, regions(triangle(null)))
        assertEquals(0, regions(triangle(5.0)))
    }

    @Test
    fun aFlatPointIsSavedAsTwoNumbersAndAFreeOneAsThree() {
        val (part, _, _) = post()
        val flat = Part().adding("flat", SketchFeature(SketchDefinition().addingPoint(1.0, 2.0).first)).first
        val text = DocumentFormat.encode(Document.of(flat))
        assertTrue("\"z\"" !in text, "a flat point has no height in the file")
        val both = Document.of(part)
        assertTrue("\"z\"" in DocumentFormat.encode(both), "a free point keeps its height")
        assertEquals(both.parts, DocumentFormat.decode(DocumentFormat.encode(both)).parts)
    }

    @Test
    fun aDiscSweptAlongFreeLinesThatTurnOutOfAnyPlane() {
        // Up 20, along X 15, then along Y 10, from the ground: three lines meeting end to end, in no one plane.
        var path = SketchDefinition()
        val corners = listOf(Vec3(0.0, 0.0, 0.0), Vec3(0.0, 0.0, 20.0), Vec3(15.0, 0.0, 20.0), Vec3(15.0, 10.0, 20.0)).map { at ->
            path.addingPoint(at.x, at.y, at.z).also { path = it.first }.second
        }
        val lines = corners.zipWithNext().map { (a, b) -> path.addingCurve { SketchCurve.Line(it, a, b) }.also { path = it.first }.second }
        // Held where they are drawn, so the path is as drawn.
        corners.forEach { path = path.constrained(SketchConstraint.Fixed(it)) }
        val (withDisc, centre) = SketchDefinition().addingPoint(0.0, 0.0)
        val disc = withDisc.addingCurve { SketchCurve.Circle(it, centre, 2.0) }.first
        val (first, profile) = Part().adding("profile", SketchFeature(disc))
        val (second, along) = first.adding("path", SketchFeature(path))
        val part = second.adding("swept", SweepFeature(ProfileDefinition.Sketched(profile), PathReference.Curves(along, lines))).first
        val evaluation = evaluated(Document.of(part))
        assertEquals(emptyList(), evaluation.problems)
        val body = evaluation.bodies.values.single()
        assertEquals(emptyList(), BodyCheck.findings(body))
        val volume = MassProperties.of(body).volume
        val expected = PI * 4.0 * 45.0
        assertTrue(abs(volume - expected) < expected * 0.01, "a tube 45 long: $volume against $expected")
    }
}
