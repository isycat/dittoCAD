package dittocad.model

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.Axis
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.SketchPlane
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Evaluator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A plane at an angle about a line (CON-08; Model: links, one link mechanism): its Facing part is the way of a place
 * turned about a line by the plane's own angle, which stays live as a parameter, and its location part keeps it on
 * the line. It follows the line, the place and the angle.
 */
class FacingTurnedTest {
    private val start = Part().withParameter("tilt", "30 deg")
        .adding("flat", ConstructionFeature(Datum.Plane(SketchPlane.XY))).first
    private val flat: FeatureId = start.features.single().id
    private val withAxis = start.adding("hinge", ConstructionFeature(Datum.Line(Axis.X, listOf("0 mm", "5 mm", "0 mm"))))
    private val hinge: FeatureId = withAxis.second
    private val made = withAxis.first.adding("tilted", ConstructionFeature(Datum.Plane()))
    private val part = made.first
    private val tilted: FeatureId = made.second

    private fun tied(part: Part, from: Anchor = Anchor.Construction(part.id, flat)): Document = Document.of(part)
        .linkingSnap(
            SnapLink(
                SnappedHandle(part.id, HandleOwner.Feature(tilted), listOf(HandleNames.FACING)),
                Anchor.Turned(part.id, from, Anchor.Construction(part.id, hinge)),
                "tilt",
            ),
        )
        .linkingSnap(
            SnapLink(SnappedHandle(part.id, HandleOwner.Feature(tilted), HandleNames.LOCATION), Anchor.Construction(part.id, hinge)),
        )

    private fun normalOf(document: Document): Vec3 {
        val evaluation = Evaluator().evaluate(document, part.id)
        assertEquals(emptyList(), evaluation.problems)
        val frame = assertIs<DatumGeometry.Plane>(evaluation.datums[tilted]).frame
        assertEquals(0.0, (frame.origin - Vec3(0.0, 5.0, 0.0)).let { it - Vec3.X * it.x }.length, WRITTEN, "on the hinge: ${frame.origin}")
        return frame.z.normalized()
    }

    private fun assertSameWay(expected: Vec3, actual: Vec3, what: String) =
        assertTrue(abs(abs(expected.normalized() dot actual) - 1) <= NEAR, "$what: expected $expected, got $actual")

    private fun turned(axis: Vec3, degrees: Double) = Transform.rotation(axis, degrees * PI / 180).direction(Vec3.Z)

    @Test
    fun aPlaneAtAnAngleAboutALineFacesThePlaneTurnedByTheAngle() =
        assertSameWay(turned(Vec3.X, 30.0), normalOf(tied(part)), "the flat plane's normal turned 30 degrees about the hinge")

    @Test
    fun aPrincipalPlaneTurnedAboutTheLineFacesItsNormalTurned() = assertSameWay(
        turned(Vec3.X, 30.0),
        normalOf(tied(part, Anchor.OnPlane(part.id, SketchPlane.XY, listOf(0.0, 0.0, 0.0)))),
        "the XY plane's normal turned 30 degrees about the hinge",
    )

    @Test
    fun itFollowsTheAngleAsTheParameterChanges() =
        assertSameWay(turned(Vec3.X, 55.0), normalOf(tied(part.withParameter("tilt", "55 deg"))), "turned 55 degrees now")

    @Test
    fun itFollowsItsAngleAsItChangesInOneEvaluator() {
        val evaluator = Evaluator()
        evaluator.evaluate(tied(part), part.id)
        val retyped = tied(part).updatingPart(part.id) {
            it.updating(tilted) { plane -> plane.copy(definition = ConstructionFeature(Datum.Plane(angle = "55 deg"))) }
        }
        val frame = assertIs<DatumGeometry.Plane>(evaluator.evaluate(retyped, part.id).datums[tilted]).frame
        assertSameWay(turned(Vec3.X, 55.0), frame.z.normalized(), "turned 55 degrees as the plane says now")
    }

    @Test
    fun itFollowsTheLineAsItTurns() {
        val turnedHinge = part.updating(hinge) {
            it.copy(definition = ConstructionFeature(Datum.Line(Axis.Y, listOf("0 mm", "5 mm", "0 mm"))))
        }
        val normal = Evaluator().evaluate(tied(turnedHinge), part.id).let { assertIs<DatumGeometry.Plane>(it.datums[tilted]).frame.z }
        assertSameWay(turned(Vec3.Y, 30.0), normal.normalized(), "turned about the hinge's new way")
    }

    private companion object {
        const val NEAR = 1e-6

        // Locations a link solves are written as typed, to a tenth of a micrometre.
        const val WRITTEN = 1e-4
    }
}
