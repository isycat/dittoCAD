package dittocad.ui

import dittocad.kernel.geometry.Circle
import dittocad.kernel.math.Vec3
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.DatumGeometry
import dittocad.viewport.EdgeKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * CON-05 (Model: links): Plane square to curve at point, from a curved edge and a point picked, is a plain plane through
 * the point facing along the curve where it passes nearest, tied to both; Line tangent to curve at point, its line
 * counterpart, runs along the curve where it passes nearest, through that place on it.
 */
class SquareToCurveWayTest {
    private val withBoss = Part().adding("boss", ExtrudeFeature(ProfileDefinition.Circle("10 mm"), "20 mm"))
    private val withPoint = withBoss.first.adding("mark", ConstructionFeature(Datum.Point()))
    private val session =
        Session(withPoint.first.updating(withPoint.second) { it.copy(location = listOf("0 mm", "10 mm", "20 mm")) }, "boss")

    @Test
    fun aPlaneSquareToTheRimAtThePointPicked() {
        val rim = session.evaluation.solids.values.single().edges.first { (it.curve as? Circle)?.frame?.origin?.z == 20.0 }
        session.view.select(
            Selection.Mixed(emptyList(), listOf(EdgeKey(withBoss.second.value, rim, emptySet())), emptyList(), listOf(withPoint.second)),
        )
        assertTrue(Workspace(session).runCommand(HoldTools.PLANE_SQUARE_TO_CURVE), "the way runs")
        session.assertMadeTied("tied to the rim and the point")
        val made = session.part.features.last().id
        val frame = assertIs<DatumGeometry.Plane>(session.evaluation.datums[made]).frame
        assertTrue((frame.origin - Vec3(0.0, 10.0, 20.0)).length <= 1e-4, "through the point: ${frame.origin}")
        assertEquals(1.0, abs(frame.z.normalized().x), 1e-6, "along the rim there: ${frame.z}")
    }

    @Test
    fun aLineTangentToTheRimWhereItPassesNearestThePoint() {
        val rim = session.evaluation.solids.values.single().edges.first { (it.curve as? Circle)?.frame?.origin?.z == 20.0 }
        session.view.select(
            Selection.Mixed(emptyList(), listOf(EdgeKey(withBoss.second.value, rim, emptySet())), emptyList(), listOf(withPoint.second)),
        )
        assertTrue(Workspace(session).runCommand(HoldTools.LINE_TANGENT_TO_CURVE), "the way runs")
        session.assertMadeTied("tied to the rim")
        val made = session.part.features.last().id
        val line = assertIs<DatumGeometry.Line>(session.evaluation.datums[made])
        assertTrue(((Vec3(0.0, 10.0, 20.0) - line.origin) cross line.direction.normalized()).length <= 1e-4, "through the rim there: $line")
        assertEquals(1.0, abs(line.direction.normalized().x), 1e-6, "along the rim there: ${line.direction}")
    }
}
