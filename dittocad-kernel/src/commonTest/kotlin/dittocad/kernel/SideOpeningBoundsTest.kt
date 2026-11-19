package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.LeaningWalls
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.interiorPoints
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What the way out of a shell opened through a side must stay within, beside a chamfer's eased band along the top: the
 * body with the side and the faces it runs smoothly on into, the rounded uprights and the sides beyond them, moved out
 * by the walls' thickness, and every other face moved in by it. A move makes faces anew as their corners split, so which way each moves is told
 * by its name; told by the face itself, the faces made anew moved in where they should have moved out.
 */
class SideOpeningBoundsTest {
    @Test
    fun everyFaceOfATrianglesBoundsLiesAtItsOffset() = holds(TRIANGLE)

    @Test
    fun everyFaceOfAParallelogramsBoundsLiesAtItsOffset() = holds(PARALLELOGRAM)

    private fun holds(points: List<Vec2>) {
        val prism = Solids.extrude(Profile.polygon(points), Frame.WORLD, HEIGHT, "p").orThrow()
        val uprights = prism.edges.filter { it.curve is Line && it.startVertex.position.z != it.endVertex.position.z }
        val column = Blends.fillet(prism, uprights, RADIUS, "u").orThrow()
        val body = Blends.chamfer(column, column.faceNamed(FaceName("p.top"))!!.edges, CHAMFER, "c").orThrow()
        val side = body.faceNamed(FaceName("p.side1"))!!
        val behind = { face: FaceName -> FaceName("s.${face.value}") }
        val wall = LeaningWalls(body, THICKNESS, Tolerance.DEFAULT).beside(side, { "s.$it.kept" }, behind).single()
        assertTrue(wall.bounds, "the chamfer's band is not flat: the way out stays within the body moved")
        val outward = outward(body)
        val measured = body.faces.mapNotNull { face ->
            val moved = wall.block.faces.filter { it.name == behind(face.name) }.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val offset = if (face.name in outward) THICKNESS else -THICKNESS
            moved.flatMap { it.interiorPoints() }.forEach { p ->
                val foot = face.surface.point(face.surface.parameters(p))
                val off = (p - foot) dot face.normalAt(foot)
                assertTrue(abs(off - offset) <= CLOSE, "${face.name} moved by $off at $p, not $offset")
            }
            face.name
        }
        assertEquals(body.faces.map { it.name }.toSet(), measured.toSet(), "the faces moved")
    }

    /** The side, the rounded uprights it runs smoothly into, and on through them every side all the way round. */
    private fun outward(body: Body): Set<FaceName> =
        body.faces.map { it.name }.filter { it.value.startsWith("p.side") || it.value.startsWith("u[") }.toSet()

    private companion object {
        const val HEIGHT = 20.0
        const val RADIUS = 1.6
        const val CHAMFER = 2.4
        const val THICKNESS = 0.96
        const val CLOSE = 1e-6

        val TRIANGLE = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(0.0, 30.0))
        val PARALLELOGRAM = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(60.0, 30.0), Vec2(20.0, 30.0))
    }
}
