package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.transformed
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Corners where fillets of different radii meet, made in turn, the largest first: every face is one a ball rolled, so an
 * outside corner stays inside the solid it was cut from and bends one way all over, and a pocket's corner the other way.
 */
class UnequalCornersTest {
    private val block = box(40.0, 30.0, 20.0, name = "box")

    private val slanted: Body = Booleans.subtract(
        block,
        box(100.0, 100.0, 200.0, Vec3(28.0, -10.0, -100.0), "cut").transformed(Transform.rotation(Vec3.Y, -0.4, Vec3(28.0, 0.0, 20.0))),
    ).orThrow()

    private val pocketed = Booleans.subtract(block, box(20.0, 12.0, 12.0, Vec3(10.0, 9.0, 10.0), "pocket")).orThrow()

    private fun corner(body: Body, top: String, side0: String, side1: String): List<Edge> =
        listOf(side0 to side1, top to side0, top to side1).flatMap { (a, b) -> Blends.edgesBetween(body, FaceName(a), FaceName(b)) }

    /** How far the points of [faces] reach out over the plane each of them touches at each of its points, [out] of them. */
    private fun mostOver(faces: List<FaceMesh>, out: Double): Double {
        val points = faces.flatMap { it.positions }
        return faces.maxOf { face ->
            face.positions.indices.maxOf { at -> points.maxOf { (it - face.positions[at]) dot face.normals[at] * out } }
        }
    }

    private fun filleted(body: Body, radii: Map<Edge, Double>): Pair<Body, List<FaceMesh>> {
        val made = Blends.filletEach(body, radii, "f").orThrow()
        checkedProperties(made)
        return made to Tessellator(0.05).mesh(made).orThrow().faces
    }

    /** A solid of flat faces that turns outwards at every edge does so still: no point of it lies over a face of [body] or of its own. */
    private fun assertBulgesOneWay(body: Body, radii: Map<Edge, Double>, case: String) {
        val (made, faces) = filleted(body, radii)
        assertTrue(checkedProperties(made).volume < checkedProperties(body).volume, "$case: only takes material away")
        val outside = body.faces.maxOf { face ->
            val on = face.edges.first().midpoint
            faces.maxOf { mesh -> mesh.positions.maxOf { (it - on) dot face.normalAt(on) } }
        }
        assertTrue(outside < 1e-9, "$case: reaches $outside mm out of the solid it was cut from")
        val over = mostOver(faces, 1.0)
        assertTrue(over < 1e-6, "$case: bends outwards by $over mm")
    }

    private fun assertBendsInward(radii: Map<Edge, Double>, case: String) {
        val (made, faces) = filleted(pocketed, radii)
        assertTrue(checkedProperties(made).volume > checkedProperties(pocketed).volume, "$case: only adds material")
        val inside = faces.filter { it.face.name.value.startsWith("f[") || it.face.name.value.startsWith("pocket") }
        val over = mostOver(inside, -1.0)
        assertTrue(over < 1e-6, "$case: bends into the wall by $over mm")
    }

    @Test
    fun aCornerOfTwoRadiiStaysInsideAndBendsOneWay() {
        for (body in listOf(block, slanted)) {
            val three = corner(body, "box.top", "box.side0", "box.side3")
            for (radii in OF_TWO) {
                assertBulgesOneWay(body, three.zip(radii).toMap(), "$radii")
            }
        }
    }

    @Test
    fun everyCornerOfASolidMayHaveTwoRadii() {
        for (body in listOf(block, slanted)) {
            assertBulgesOneWay(body, body.edges.withIndex().associate { (at, edge) -> edge to if (at % 2 == 0) 2.0 else 1.5 }, "in turn")
        }
    }

    @Test
    fun aPocketsCornerOfTwoRadiiBendsOneWayToo() {
        val three = corner(pocketed, "pocket.bottom", "pocket.side0", "pocket.side1")
        for (radii in listOf(listOf(4.0, 2.0, 2.0), listOf(1.0, 3.0, 3.0), listOf(2.0, 1.0, 2.0))) {
            assertBendsInward(three.zip(radii).toMap(), "$radii")
        }
    }

    @Test
    fun theOrderTheRadiiAreGivenInChangesNothing() {
        val three = corner(block, "box.top", "box.side0", "box.side1").zip(listOf(8.0, 3.0, 3.0))
        val volumes = listOf(three, three.reversed()).map { checkedProperties(filleted(block, it.toMap()).first).volume }
        assertNear(volumes[0], volumes[1], 1e-9, "the volume")
    }

    /**
     * Of three radii the two larger fillets run straight on to where they meet, and the smallest ball rolls round the largest
     * and on along that line to a point: one ring and one tube of three sides, whichever edge has which radius.
     */
    @Test
    fun aCornerOfThreeRadiiIsRolledByTheSmallestBall() {
        for (body in listOf(block, slanted, pocketed)) {
            val inside = body === pocketed
            val three = if (inside) {
                corner(body, "pocket.bottom", "pocket.side0", "pocket.side1")
            } else {
                corner(body, "box.top", "box.side0", "box.side3")
            }
            for (radii in OF_THREE) {
                val sized = three.zip(radii).toMap()
                if (inside) assertBendsInward(sized, "$radii") else assertBulgesOneWay(body, sized, "$radii")
                val made = filleted(body, sized).first
                val corner = made.faces.filter { it.surface is Pipe }
                assertEquals(listOf(3), corner.map { it.edges.size }, "$radii: one thin face of three sides")
                assertEquals(SMALLEST, (corner.single().surface as Pipe).radius, "$radii: rolled by the smallest ball")
                assertEquals(1, made.faces.count { it.surface is Torus }, "$radii: one ring round the largest")
            }
        }
    }

    @Test
    fun everyCornerOfASolidMayHaveThreeRadii() {
        val along = block.edges.associateWith { edge ->
            val run = edge.endVertex.position - edge.startVertex.position
            when {
                abs(run.y) > 1.0 -> 3.0
                abs(run.z) > 1.0 -> 4.0
                else -> 2.0
            }
        }
        assertBulgesOneWay(block, along, "by direction")
    }

    /** The smallest ball reaches the larger fillets here in the other order than its edge does. */
    @Test
    fun threeRadiiAtALeaningCornerWhereNoEdgeLeadsTheBallAreRefused() {
        val three = corner(slanted, "box.bottom", "box.side0", "cut.side3").zip(listOf(4.0, 2.0, 3.0)).toMap()
        assertEquals(DIFFERENT, assertIs<Outcome.Failed>(Blends.filletEach(slanted, three, "f")).failure.message)
    }

    @Test
    fun varyingRadiiThatDifferAtACornerAreRefused() {
        val refused = Blends.filletVarying(block, corner(block, "box.top", "box.side0", "box.side1"), 2.0, 4.0, "f")
        assertEquals(DIFFERENT, assertIs<Outcome.Failed>(refused).failure.message)
    }

    private companion object {
        val OF_TWO = listOf(
            listOf(8.0, 3.0, 3.0),
            listOf(3.0, 8.0, 8.0),
            listOf(2.0, 3.0, 2.0),
            listOf(3.0, 1.0, 3.0),
            listOf(4.0, 3.9, 3.9),
        )
        const val SMALLEST = 2.0
        val OF_THREE = listOf(2.0, 3.5, 5.0).let { sizes ->
            sizes.flatMap { a -> (sizes - a).map { b -> listOf(a, b, sizes.sum() - a - b) } }
        }
        const val DIFFERENT = "fillets of different radii meeting at a corner are not built yet"
    }
}
