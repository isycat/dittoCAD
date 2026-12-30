package dittocad.kernel.boolean

import dittocad.kernel.assertNear
import dittocad.kernel.box
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NetBoundsTest {
    private val knots = listOf(0.0, 0.0, 1.0, 1.0)

    private fun diagonalWall(): Body {
        val block = box(10.0, 4.0, 12.0)
        val grid = listOf(0.0, 10.0).map { x -> listOf(Vec3(x, 0.0, 0.0), Vec3(x, 0.0, 12.0)) }
        val patch = BSplineSurface(1, 1, knots, knots, grid)
        return Body(
            block.faces.map { face ->
                if (face.edges.all { it.midpoint.y == 0.0 }) Face(patch, true, face.loops, face.name, face.origins) else face
            },
        ).transformed(Transform.rotation(Vec3.Z, PI / 4))
    }

    @Test
    fun blocksInsideTheBoxButBeyondTheSlantedPatchAddNoPairs() {
        val stock = diagonalWall()
        val bite = box(2.0, 2.0, 2.0, Vec3(2.0, 1.5, 2.0), "bite")
        val expected = Booleans.intersect(stock, bite).orThrow()
        assertNear(2.25, expected.properties.volume)
        val counts = listOf(10, 1000).map { count ->
            val outside = List(count) { i -> box(0.5, 0.5, 4.0 / count, Vec3(6.0, 1.0, 1.0 + 8.0 * i / count), "out$i") }
            val tool = Body(bite.faces + outside.flatMap { it.faces })
            val before = BooleanWork.pairs
            val result = Booleans.intersect(stock, tool).orThrow()
            val pairs = BooleanWork.pairs - before
            assertTrue(BodyCheck.findings(result).isEmpty())
            assertNear(expected.properties.volume, result.properties.volume)
            assertNear(expected.properties.centroid, result.properties.centroid)
            assertEquals(expected.faces.map { it.name }, result.faces.map { it.name })
            pairs
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
