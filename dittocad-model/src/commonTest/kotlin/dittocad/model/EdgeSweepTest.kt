package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PathReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SweepFeature
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A sketch's regions carried along edges of the part: volumes as Pappus's theorem gives them, the edges followed. */
class EdgeSweepTest {
    /** A sketch on [plane] of one circle of [radius] round ([x], [y]) in its coordinates. */
    private fun disc(radius: Double, x: Double, y: Double, plane: SketchPlane = SketchPlane.XY): SketchDefinition {
        val (sketch, centre) = SketchDefinition(plane = plane).addingPoint(x, y)
        return sketch.addingCurve { SketchCurve.Circle(it, centre, radius) }.first
    }

    /** The part with [profile] drawn after [solid] and carried along the edges between the faces [edges] names. */
    private fun swept(solid: Part, profile: SketchDefinition, edges: List<EdgeReference>): Pair<Part, FeatureId> {
        val (drawn, sketch) = solid.adding("profile", SketchFeature(profile))
        return drawn.adding("swept", SweepFeature(ProfileDefinition.Sketched(sketch), PathReference.Edges(edges)))
    }

    private fun bodyOf(part: Part, feature: FeatureId): Body = Evaluator().evaluate(part).let { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.bodies.getValue(BodyId(feature.value)).also { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun edgeBetween(body: Body, pick: (dittocad.kernel.topology.Edge) -> Boolean): EdgeReference {
        val edge = body.edges.first(pick)
        val (first, second) = body.faces.filter { edge in it.edges }.map { FaceReference(it.name.value) }
        return EdgeReference(first, second)
    }

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-6 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun aDiscCarriedRoundADiscsTopEdgeIsATorus() {
        val (solid, puck) = Part().adding("puck", ExtrudeFeature(ProfileDefinition.Circle("20 mm"), "10 mm"))
        val top = edgeBetween(bodyOf(solid, puck)) { edge ->
            edge.curve is Circle && edge.startVertex.position.z > 5.0
        }
        val rim = edgeBetweenPoint(bodyOf(solid, puck))
        // A disc of radius 2 square to the rim where it crosses the XZ plane: round it, a torus.
        val (part, sweep) = swept(solid, disc(2.0, rim.first, rim.second, SketchPlane.XZ), listOf(top))
        assertNear(2 * PI * 20.0 * PI * 4.0, MassProperties.of(bodyOf(part, sweep)).volume, "the torus")
        assertEquals(part, DocumentFormat.decode(DocumentFormat.encode(Document.of(part))).parts.single(), "reads back as written")
    }

    /** Where the puck's top rim starts, in the XZ plane's coordinates: x across, the model's z up. */
    private fun edgeBetweenPoint(body: Body): Pair<Double, Double> {
        val rim = body.edges.first { it.curve is Circle && it.startVertex.position.z > 5.0 }.startVertex.position
        assertNear(0.0, rim.y, "the rim's seam on the XZ plane")
        return rim.x to rim.z
    }

    @Test
    fun aDiscCarriedAlongABoxsUprightEdgeIsARodAndFollowsItAsTheBoxGrows() {
        val (solid, box) = Part().adding("box", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))
        val upright = { body: Body ->
            body.edges.first { it.curve is Line && abs(it.startVertex.position.z - it.endVertex.position.z) > 1.0 }
        }
        val body = bodyOf(solid, box)
        val edge = upright(body)
        val foot = listOf(edge.startVertex.position, edge.endVertex.position).minBy { it.z }
        val (part, sweep) = swept(solid, disc(1.5, foot.x, foot.y), listOf(edgeBetween(body) { it === edge }))
        assertNear(PI * 1.5 * 1.5 * 20.0, MassProperties.of(bodyOf(part, sweep)).volume, "the rod")
        val taller = part.updating(box) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "35 mm")) }
        assertNear(PI * 1.5 * 1.5 * 35.0, MassProperties.of(bodyOf(taller, sweep)).volume, "the rod follows the edge")
    }

    @Test
    fun anEdgeNotReachingTheProfilesPlaneIsRefusedSayingSo() {
        val (solid, box) = Part().adding("box", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))
        val body = bodyOf(solid, box)
        val high =
            edgeBetween(body) { edge -> edge.curve is Line && edge.startVertex.position.z > 10.0 && edge.endVertex.position.z > 10.0 }
        // Drawn on the XY plane, at the foot, square to nothing the top edge reaches.
        val (part, sweep) = swept(solid, disc(1.0, 0.0, 0.0), listOf(high))
        val outcome = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(part).outcomes.getValue(sweep))
        assertTrue("plane its profile is drawn on" in outcome.problem.message, outcome.problem.message)
    }

    @Test
    fun aSweepSavedBeforePathsSaidTheirKindReadsAsTheCurvesItRanAlong() {
        val (drawn, profile) = Part().adding("profile", SketchFeature(disc(1.0, 0.0, 0.0)))
        val (pathed, path) = drawn.adding("path", SketchFeature(disc(5.0, 0.0, 0.0, SketchPlane.XZ)))
        val curve = (pathed.feature(path).definition as SketchFeature).sketch.curves.single().id
        val (part, _) = pathed.adding("swept", SweepFeature(ProfileDefinition.Sketched(profile), PathReference.Curves(path, listOf(curve))))
        val now = DocumentFormat.encode(Document.of(part))
        val kind = Regex(""""kind": "curves",\s*""")
        assertTrue(kind.containsMatchIn(now), "a path says its kind now")
        val before = now.replace(kind, "").replace(Regex(""""version": \d+"""), "\"version\": 130")
        assertEquals(part, DocumentFormat.decode(before).parts.single(), "read as the curves it ran along")
    }

    @Test
    fun aBoxsTopFaceCarriedDownItsUprightEdgeIsTheBoxAndFollowsTheFace() {
        val (solid, box) = Part().adding("box", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))
        val body = bodyOf(solid, box)
        val upright = edgeBetween(body) { it.curve is Line && abs(it.startVertex.position.z - it.endVertex.position.z) > 1.0 }
        val top = ProfileDefinition.Face(FaceLink(BodyId(box.value), "${box.value}.top"))
        val (part, sweep) = solid.adding("swept", SweepFeature(top, PathReference.Edges(listOf(upright))))
        assertNear(40.0 * 30.0 * 20.0, MassProperties.of(bodyOf(part, sweep)).volume, "the box again")
        val wider = part.updating(box) {
            it.copy(definition = (it.definition as ExtrudeFeature).copy(profile = ProfileDefinition.Rectangle("50 mm", "30 mm")))
        }
        assertNear(50.0 * 30.0 * 20.0, MassProperties.of(bodyOf(wider, sweep)).volume, "the face followed as it grew")
    }
}
