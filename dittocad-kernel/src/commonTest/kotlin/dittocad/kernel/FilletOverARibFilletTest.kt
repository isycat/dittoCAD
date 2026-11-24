package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Heals
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A rib standing out of a round post, its top edges rounded, and then its foot where it meets the post rounded by a
 * larger fillet that runs across the small ones too. Deleting the small fillets takes the large one off, then the
 * small ones, and puts the large one back on the edges still there: the pieces of it that ran along the small fillets
 * go with them, and what those ran along is no rail joined on over the rest (the door stop's radius 1 deletes under its
 * radius 4 fillet).
 */
class FilletOverARibFilletTest {
    private fun ribbed(small: Boolean): Body {
        val post = cylinder(POST, HEIGHT, name = "post")
        val rib = box(LONG, WIDE, TALL, Vec3(0.0, -WIDE / 2, 0.0), "rib")
        val joined = Booleans.union(post, rib).orThrow()
        val topped = if (small) Blends.fillet(joined, topEdges(joined), SMALL, "small").orThrow() else joined
        return Blends.fillet(topped, footEdges(topped), BIG, "big").orThrow()
    }

    /** The rib's two long top edges. */
    private fun topEdges(body: Body): List<Edge> = body.edges.filter { edge ->
        ends(edge).all { abs(it.z - TALL) < 1e-9 && abs(abs(it.y) - WIDE / 2) < 1e-9 } &&
            abs(edge.startVertex.position.x - edge.endVertex.position.x) > 1.0
    }

    /** The edges where the rib, its top fillets among it, meets the post's side: all but its top and bottom circles. */
    private fun footEdges(body: Body): List<Edge> {
        val side = postSide(body)
        return side.edges.filterNot { edge -> ends(edge).all { abs(it.z) < 1e-9 || abs(it.z - HEIGHT) < 1e-9 } }
    }

    private fun postSide(body: Body): Face = body.faces.single { face ->
        (face.surface as? Cylinder)?.radius?.let { abs(it - POST) < 1e-9 } == true
    }

    private fun ends(edge: Edge): List<Vec3> = listOf(edge.startVertex.position, edge.endVertex.position)

    @Test
    fun theSmallFilletsUnderTheFootsFilletAreDeleted() {
        val body = ribbed(small = true)
        val small = body.faces.filter { it.name.value.startsWith("small") }.map { it.name }.toSet()
        assertEquals(2, small.size, "a small fillet along each top edge")
        val deleted = Heals.deleteFaces(body, small).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(deleted).map { it.message }, "the check")
        assertEquals(emptyList(), deleted.faces.map { it.name.value }.filter { it.startsWith("small") }, "the small fillets left")
        assertNear(ribbed(small = false).properties.volume, deleted.properties.volume, 1e-9, "beside the rib rounded at its foot alone:")
    }

    private companion object {
        const val POST = 5.0
        const val HEIGHT = 20.0
        const val LONG = 15.0
        const val WIDE = 4.0
        const val TALL = 8.0
        const val SMALL = 1.0
        const val BIG = 2.0
    }
}
