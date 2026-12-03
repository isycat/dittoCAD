package dittocad.model

import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.Axis
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.SketchPoints
import dittocad.model.evaluation.edgePointAt
import dittocad.model.evaluation.notHolding
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Places named by construction and by other places (Model: links, one link mechanism): a link part ties a thing to a
 * construction point, plane or line, to the point between two places, to where lines and planes meet, and its rotation
 * to the way square to two others. What it is tied to comes first in the order, and it follows as that moves.
 */
class ConstructionAnchorsTest {
    private fun Part.held(name: String, datum: Datum): Pair<Part, FeatureId> = adding(name, ConstructionFeature(datum))

    private fun Document.tying(part: Part, feature: FeatureId, names: List<String>, to: Anchor) =
        linkingSnap(SnapLink(SnappedHandle(part.id, HandleOwner.Feature(feature), names), to))

    private fun Evaluation.point(feature: FeatureId) = assertIs<DatumGeometry.Point>(datums[feature]).at

    private fun Evaluation.plane(feature: FeatureId) = assertIs<DatumGeometry.Plane>(datums[feature]).frame

    private fun assertNear(expected: Vec3, actual: Vec3, what: String) =
        assertTrue((expected - actual).length <= NEAR, "$what: expected $expected, got $actual")

    @Test
    fun aPointTiedToAConstructionPointMadeAfterItFollowsIt() {
        // The tied point is made first in the list; the link puts the point it is tied to first in the order.
        val (first, tied) = Part().withParameter("h", "12 mm").held("tied", Datum.Point())
        val (part, target) = first.held("target", Datum.Point(listOf("5 mm", "-3 mm", "h")))
        val document = Document.of(part).tying(part, tied, HandleNames.LOCATION, Anchor.Construction(part.id, target))
            .updatingPart(part.id) { it.withParameter("h", "30 mm") }
        val evaluation = Evaluator().evaluate(document, part.id)
        assertEquals(emptyList(), evaluation.problems)
        assertNear(Vec3(5.0, -3.0, 30.0), evaluation.point(tied), "it stands on the point, moved")
        assertEquals(1, evaluation.links.held.size, "held by the model, none left to the window")
    }

    @Test
    fun aPointMidwayBetweenTwoConstructionPointsFollowsBoth() {
        val (one, a) = Part().withParameter("x", "10 mm").held("a", Datum.Point(listOf("x", "0 mm", "0 mm")))
        val (two, b) = one.held("b", Datum.Point(listOf("0 mm", "20 mm", "4 mm")))
        val (part, middle) = two.held("middle", Datum.Point())
        val between = Anchor.Between(part.id, listOf(Anchor.Construction(part.id, a), Anchor.Construction(part.id, b)))
        val document = Document.of(part).tying(part, middle, HandleNames.LOCATION, between)
            .updatingPart(part.id) { it.withParameter("x", "40 mm") }
        val evaluation = Evaluator().evaluate(document, part.id)
        assertEquals(emptyList(), evaluation.problems)
        assertNear(Vec3(20.0, 10.0, 2.0), evaluation.point(middle), "midway between them")
    }

    @Test
    fun aPlaneThroughTwoConstructionLinesFollowsThem() {
        val (one, along) = Part().withParameter("h", "8 mm").held("along", Datum.Line(Axis.X, listOf("0 mm", "0 mm", "h")))
        val (two, across) = one.held("across", Datum.Line(Axis.Y, listOf("0 mm", "0 mm", "h")))
        // A plane is its own XY: this one is turned to stand upright, facing X, before it is tied.
        val (held, plane) = two.held("plane", Datum.Plane(SketchPlane.XY))
        val part = held.updating(plane) { it.copy(rotation = listOf("0 deg", "90 deg", "0 deg")) }
        val lines = listOf(Anchor.Construction(part.id, along), Anchor.Construction(part.id, across))
        val document = Document.of(part)
            .tying(part, plane, listOf(HandleNames.FACING), Anchor.Square(part.id, lines))
            .tying(part, plane, HandleNames.LOCATION, Anchor.Meeting(part.id, lines))
        val flat = Evaluator().evaluate(document.updatingPart(part.id) { it.withParameter("h", "25 mm") }, part.id)
        assertEquals(emptyList(), flat.problems)
        assertTrue(abs(abs(flat.plane(plane).z dot Vec3.Z) - 1) <= NEAR, "square to both lines: ${flat.plane(plane).z}")
        assertNear(Vec3(0.0, 0.0, 25.0), flat.plane(plane).origin, "where they cross, raised")
        val upright = document.updatingPart(part.id) { p ->
            p.updating(across) { it.copy(definition = ConstructionFeature(Datum.Line(Axis.Z, listOf("0 mm", "0 mm", "h")))) }
        }
        val turned = Evaluator().evaluate(upright, part.id)
        assertEquals(emptyList(), turned.problems)
        assertTrue(abs(abs(turned.plane(plane).z dot Vec3.Y) - 1) <= NEAR, "turned with the second line: ${turned.plane(plane).z}")
    }

    @Test
    fun aPointWhereALineMeetsAPlaneFollowsThePlane() {
        val (one, line) = Part().held("line", Datum.Line(Axis.Z, listOf("3 mm", "4 mm", "0 mm")))
        val (two, floor) = one.withParameter("h", "6 mm").held("floor", Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "h")))
        val (part, point) = two.held("point", Datum.Point())
        val meeting = Anchor.Meeting(part.id, listOf(Anchor.Construction(part.id, line), Anchor.Construction(part.id, floor)))
        val document = Document.of(part).tying(part, point, HandleNames.LOCATION, meeting)
            .updatingPart(part.id) { it.withParameter("h", "11 mm") }
        val evaluation = Evaluator().evaluate(document, part.id)
        assertEquals(emptyList(), evaluation.problems)
        assertNear(Vec3(3.0, 4.0, 11.0), evaluation.point(point), "where the line passes through the raised plane")
    }

    @Test
    fun aLineHeldFacingAStraightEdgeRunsAlongIt() {
        val (plated, plate) = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "20 mm"))
        val (part, line) = plated.held("line", Datum.Line(Axis.Z))
        val made = Evaluator().evaluate(part)
        val edge = assertNotNull(
            edgePointAt(part.id, dittocad.model.document.BodyId(plate.value), Vec3(35.0, 0.0, 0.0), NEAR, made.solids),
        )
        val evaluation = Evaluator().evaluate(Document.of(part).tying(part, line, listOf(HandleNames.FACING), edge), part.id)
        assertEquals(emptyList(), evaluation.problems)
        val way = assertIs<DatumGeometry.Line>(evaluation.datums[line]).direction
        assertTrue(abs(abs(way dot Vec3.X) - 1) <= NEAR, "along the edge: $way")
    }

    @Test
    fun aPartTiedToAConstructionPointThatIsGoneSaysSo() {
        val (one, target) = Part().held("target", Datum.Point(listOf("1 mm", "2 mm", "3 mm")))
        val (part, tied) = one.held("tied", Datum.Point())
        val link = SnapLink(SnappedHandle(part.id, HandleOwner.Feature(tied), HandleNames.LOCATION), Anchor.Construction(part.id, target))
        val made = Evaluator().evaluate(part)
        assertNull(link.notHolding(made.solids, made.datums), "holds while the point is there")
        val gone = Evaluator().evaluate(part.copy(features = part.features.filterNot { it.id == target }))
        assertNotNull(link.notHolding(gone.solids, gone.datums), "says so once it is gone")
    }

    @Test
    fun aPointTiedToASketchPointFollowsTheSketchAsItsPlaneRises() {
        val (drawn, corner) = SketchDefinition(origin = listOf("0 mm", "0 mm", "h")).addingPoint(7.0, 4.0)
        val (sketched, sketch) = Part().withParameter("h", "10 mm").adding("outline", SketchFeature(drawn))
        val (part, tied) = sketched.held("tied", Datum.Point())
        val document = Document.of(part).tying(part, tied, HandleNames.LOCATION, Anchor.Sketched(part.id, sketch, corner))
            .updatingPart(part.id) { it.withParameter("h", "25 mm") }
        val evaluation = Evaluator().evaluate(document, part.id)
        assertEquals(emptyList(), evaluation.problems)
        assertNear(Vec3(7.0, 4.0, 25.0), evaluation.point(tied), "on the sketch's point, raised with its plane")
        assertEquals(1, evaluation.links.held.size, "held by the model")
    }

    @Test
    fun aPointTiedToASketchPointThatIsGoneSaysSo() {
        val (drawn, corner) = SketchDefinition().addingPoint(7.0, 4.0)
        val (sketched, sketch) = Part().adding("outline", SketchFeature(drawn))
        val (part, tied) = sketched.held("tied", Datum.Point())
        val link =
            SnapLink(SnappedHandle(part.id, HandleOwner.Feature(tied), HandleNames.LOCATION), Anchor.Sketched(part.id, sketch, corner))
        val gone = Document.of(part.updating(sketch) { it.copy(definition = SketchFeature(SketchDefinition())) }).linkingSnap(link)
        val evaluation = Evaluator().evaluate(gone, part.id)
        assertNotNull(
            link.notHolding(evaluation.solids, evaluation.datums, SketchPoints.of(evaluation.sketches)),
            "the point it was tied to is not drawn",
        )
    }

    private companion object {
        const val NEAR = 1e-6
    }
}
