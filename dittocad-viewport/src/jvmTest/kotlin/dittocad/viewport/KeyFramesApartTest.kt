@file:OptIn(InPart::class)

package dittocad.viewport

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A key keeps apart where its solid is drawn and how the solid stands in its part: what is worked with the solid's own
 * faces and edges goes back to where the solid stands, and what is written into the part's features into the part's own
 * frame, through the solid's own motion there and nothing of where the view draws the part.
 */
class KeyFramesApartTest {
    private val body = Solids.box(Vec3(10.0, 4.0, 2.0), "box").orThrow()
    private val own = Transform.translation(Vec3(5.0, 0.0, 0.0)) after Transform.rotation(Vec3(0.0, 0.0, 1.0), 0.4)
    private val view = Transform.translation(Vec3(0.0, 30.0, -7.0)) after Transform.rotation(Vec3(1.0, 1.0, 0.0).normalized(), 0.9)

    // Drawn: the solid moved into its part, then the part where the view draws it.
    private val drawn = view after own

    @Test
    fun aDrawnPointGoesBackToItsSolidAndIntoItsPartApart() {
        val face = body.faces.first()
        val key = FaceKey("placed", face, drawn, own)
        val standing = face.bounds.center
        val at = drawn.point(standing)
        assertTrue(key.standingAt(at).distanceTo(standing) <= NEAR, "back where the solid stands")
        assertTrue(key.inPart(at).distanceTo(own.point(standing)) <= NEAR, "in the part's own frame")
        assertTrue(key.inPartAlong(drawn.direction(Vec3.X)).distanceTo(own.direction(Vec3.X)) <= NEAR, "a direction in the part's frame")
        val edge = face.edges.first()
        val edgeKey = EdgeKey("placed", edge, emptySet(), drawn, own)
        assertTrue(edgeKey.distanceTo(drawn.point(edge.midpoint)) <= NEAR, "an edge's distance worked where its solid stands")
        val vertex = edge.startVertex
        val corner = VertexKey("placed", vertex, emptySet(), drawn, own)
        assertTrue(corner.inPart().distanceTo(own.point(vertex.position)) <= NEAR, "a corner in the part's frame")
        assertTrue(corner.position.distanceTo(drawn.point(vertex.position)) <= NEAR, "a corner where drawn")
    }

    private companion object {
        const val NEAR = 1e-9
    }
}
