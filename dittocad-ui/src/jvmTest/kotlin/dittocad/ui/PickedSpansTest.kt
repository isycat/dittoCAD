package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Vertex
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.EdgeKey
import dittocad.viewport.VertexKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** An edge's length, or two corners' distance, typed where it is drawn: the face that ends it moves to make it so. */
class PickedSpansTest {
    // A 40 x 30 block from the origin, 20 tall.
    private val session =
        Session(Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first, "block")

    private fun body() = session.evaluation.bodies.getValue(BodyId("F1"))

    private fun corner(at: Vec3): Vertex = body().edges.flatMap { listOf(it.startVertex, it.endVertex) }.first {
        it.position.distanceTo(at) <
            1e-9
    }

    private fun volume() = MassProperties.of(body()).volume

    private fun type(expression: String) {
        val size = assertNotNull(session.pickedSpanSize(), "drawn to type into")
        session.setShownSize(null, null, size, expression)
        assertEquals(emptyList(), session.evaluation.problems)
    }

    @Test
    fun anUpstandingEdgeTypedLongerRaisesTheTop() {
        val edge = body().edges.first { edge ->
            edge.curve is Line && abs((edge.endVertex.position - edge.startVertex.position).normalized() dot Vec3.Z) > 0.999
        }
        session.view.select(Selection.Edges(listOf(EdgeKey("F1", edge, emptySet()))))
        assertEquals("20 mm", session.pickedSpanSize()?.expression)
        type("35 mm")
        assertEquals(40.0 * 30.0 * 35.0, volume(), 1e-6)
    }

    @Test
    fun twoCornersAlongTheBlockTypedApartMoveItsEnd() {
        session.view.select(
            Selection.Vertices(
                listOf(VertexKey("F1", corner(Vec3.ZERO), emptySet()), VertexKey("F1", corner(Vec3(40.0, 0.0, 0.0)), emptySet())),
            ),
        )
        type("50 mm")
        assertEquals(50.0 * 30.0 * 20.0, volume(), 1e-6)
    }

    @Test
    fun twoCornersAcrossADiagonalHaveNoFaceToMove() {
        session.view.select(
            Selection.Vertices(
                listOf(VertexKey("F1", corner(Vec3.ZERO), emptySet()), VertexKey("F1", corner(Vec3(40.0, 30.0, 0.0)), emptySet())),
            ),
        )
        assertNull(session.pickedSpanSize(), "shown, not typed into")
    }

    private fun abs(x: Double) = kotlin.math.abs(x)
}
