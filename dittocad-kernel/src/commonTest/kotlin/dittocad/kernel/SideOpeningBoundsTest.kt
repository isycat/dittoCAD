package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.LeaningWalls
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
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
 * What the way out of a shell opened through a round side must stay within, beside a chamfer's cone along the top: the
 * body with the side and the faces it runs smoothly on into, the rounded uprights and the sides beyond them, moved out
 * by the walls' thickness, and every other face moved in by it. A move makes faces anew as their corners split, so which way each moves is told
 * by its name; told by the face itself, the faces made anew moved in where they should have moved out.
 */
class SideOpeningBoundsTest {
    @Test
    fun everyFaceOfATrianglesBoundsLiesAtItsOffset() = holds(TRIANGLE, 40.0)

    @Test
    fun everyFaceOfAParallelogramsBoundsLiesAtItsOffset() = holds(PARALLELOGRAM, 40.0)

    /** The outline through [points], its second side an arc about a centre [back] behind the middle of its chord. */
    private fun outline(points: List<Vec2>, back: Double): Profile {
        val (from, to) = points[1] to points[2]
        val chord = to - from
        val centre = (from + to) * 0.5 + Vec2(-chord.y, chord.x) * (back / chord.length)
        val rest = (points.drop(3) + points.first()).map { Segment.LineTo(it) }
        return Profile(ProfileLoop.Path(points.first(), listOf(Segment.LineTo(from), Segment.ArcTo(to, centre, true)) + rest))
    }

    private fun holds(points: List<Vec2>, back: Double) {
        val prism = Solids.extrude(outline(points, back), Frame.WORLD, HEIGHT, "p").orThrow()
        val uprights = prism.edges.filter { it.curve is Line && it.startVertex.position.z != it.endVertex.position.z }
        val column = Blends.fillet(prism, uprights, RADIUS, "u").orThrow()
        val body = Blends.chamfer(column, column.faceNamed(FaceName("p.top"))!!.edges, CHAMFER, "c").orThrow()
        val side = body.faceNamed(FaceName("p.side1"))!!
        val behind = { face: FaceName -> FaceName("s.${face.value}") }
        val wall = LeaningWalls(body, THICKNESS, Tolerance.DEFAULT).beside(side, { "s.$it.kept" }, behind).single()
        assertTrue(wall.bounds, "the chamfer's cone is not flat: the way out stays within the body moved")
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
        const val CHAMFER = 1.2
        const val THICKNESS = 0.96
        const val CLOSE = 1e-6

        val TRIANGLE = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(0.0, 30.0))
        val PARALLELOGRAM = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(60.0, 30.0), Vec2(20.0, 30.0))
    }
}
