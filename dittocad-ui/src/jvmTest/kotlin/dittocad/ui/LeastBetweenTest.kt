package dittocad.ui

import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Annotation
import dittocad.viewport.EdgeKey
import dittocad.viewport.VertexKey
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/** The least distance between any two picks, edges and corners too, within their ends and bounds, drawn on the model. */
class LeastBetweenTest {
    // A 40 x 30 x 20 block from the origin, and a 10 mm cube beside it from (60, 40, 0).
    private val session = Session(
        Part()
            .adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
            .adding(
                "cube",
                ExtrudeFeature(
                    ProfileDefinition.Rectangle("10 mm", "10 mm"),
                    "10 mm",
                    origin = listOf("60 mm", "40 mm", "0 mm"),
                    operation = Operation.NewBody,
                ),
            ).first,
        "two",
    )

    private fun edge(body: String, from: Vec3, to: Vec3): Edge = session.evaluation.bodies.getValue(BodyId(body)).edges.first { edge ->
        edge.curve is Line &&
            setOf(edge.startVertex.position, edge.endVertex.position).all { p -> p.distanceTo(from) < 1e-9 || p.distanceTo(to) < 1e-9 }
    }

    private fun spans() = annotationsOf(session).filterIsInstance<Annotation.Span>().map { it.from.distanceTo(it.to) }

    private fun assertShown(length: Double) = assertTrue(spans().any { kotlin.math.abs(it - length) < 1e-6 }, "$length among ${spans()}")

    @Test
    fun twoEdgesWhoseLinesPassNearerThanTheyDoShowHowNearTheyCome() {
        val upright = edge("F1", Vec3(40.0, 30.0, 0.0), Vec3(40.0, 30.0, 20.0))
        val across = edge("F2", Vec3(60.0, 40.0, 10.0), Vec3(70.0, 40.0, 10.0))
        session.view.select(Selection.Edges(listOf(EdgeKey("F1", upright, emptySet()), EdgeKey("F2", across, emptySet()))))
        assertShown(sqrt(20.0 * 20.0 + 10.0 * 10.0))
    }

    @Test
    fun aCornerBesideAFaceShowsHowNearItComesToTheFaceItself() {
        val top = session.view.shown.faces.single { it.body == "F1" && it.face.name.value == "F1.top" }
        val corner = edge("F2", Vec3(60.0, 40.0, 10.0), Vec3(70.0, 40.0, 10.0)).startVertex.takeIf { it.position.x == 60.0 }
            ?: edge("F2", Vec3(60.0, 40.0, 10.0), Vec3(70.0, 40.0, 10.0)).endVertex
        session.view.select(Selection.Mixed(listOf(top), emptyList(), listOf(VertexKey("F2", corner, emptySet()))))
        assertShown(10.0) // square to the top's plane
        assertShown(sqrt(20.0 * 20.0 + 10.0 * 10.0 + 10.0 * 10.0)) // to the top's nearest corner
    }
}
