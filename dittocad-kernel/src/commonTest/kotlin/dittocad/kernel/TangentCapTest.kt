package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun bentTube(gap: Double): Body {
    val profile = listOf(
        -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0,
        1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0,
    )
    val offsets = listOf(-gap, -0.10, 0.02)
    val centres = offsets.mapIndexed { i, dx -> Vec3(5.0 + dx, 0.0, 2.0 * i) }
    val net = profile.map { (x, y) -> centres.map { it + Vec3(x, y, 0.0) } }
    val weights = profile.indices.map { i -> List(centres.size) { if (i % 2 == 0) 1.0 else sqrt(0.5) } }
    val u = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 2.0, 2.0, 3.0, 3.0, 4.0, 4.0, 4.0)
    val v = listOf(0.0, 0.0, 0.0, 4.0, 4.0, 4.0)
    val surface = BSplineSurface(2, 2, u, v, net, weights)
    fun rim(c: Vec3): Edge {
        val pt = Vertex(c - Vec3.X)
        return Edge(Circle(Frame(c, -Vec3.X, -Vec3.Y), 1.0), 0.0, 2 * PI, pt, pt)
    }
    val low = rim(centres.first() + Vec3.X * gap)
    val high = rim(centres.last())
    val line = Edge(checkNotNull(surface.seam), 0.0, 4.0, low.startVertex, high.startVertex)
    val loop = Loop(listOf(Coedge(low, true), Coedge(line, true), Coedge(high, false), Coedge(line, false)))
    val side = Face(surface, true, listOf(loop), FaceName("tube"))
    fun lid(edge: Edge, up: Boolean, name: String) =
        Face(Plane((edge.curve as Circle).frame), up, listOf(Loop(listOf(Coedge(edge, up)))), FaceName(name))
    return Body(listOf(side, lid(low, false, "start"), lid(high, true, "end")))
}

class TangentCapTest {
    private val shaft = cylinder(4.0, 1.5, Frame(-Vec3.Z, Vec3.X, Vec3.Y))

    @Test
    fun theCutReachesTheTangentCornerOnlyFromInside() {
        val corner = Vec3.X * 4.0
        val nominal = MassProperties.of(Booleans.intersect(bentTube(0.0), shaft).orThrow()).volume
        for (gap in listOf(0.0004, 0.0007, -0.0004)) {
            val tube = bentTube(gap)
            val fit = Tolerance.DEFAULT.over(tube)
            assertEquals(emptyList(), BodyCheck.findings(tube, fit))
            val volumes = listOf(tube to shaft, shaft to tube).map { (a, b) ->
                val cut = Booleans.intersect(a, b).orThrow()
                assertEquals(1, cut.shells.size)
                assertEquals(3, cut.faces.size)
                assertEquals(emptyList(), BodyCheck.findings(cut, fit))
                assertEquals(gap > 0, cut.edges.any { it.distanceTo(corner) <= Tolerance.DEFAULT.linear })
                MassProperties.of(cut).volume
            }
            assertTrue(volumes.all { it > 0 && (it - nominal) * gap > 0 })
            assertEquals(volumes.first(), volumes.last(), Tolerance.DEFAULT.linear)
        }
    }

    @Test
    fun aLongShaftMeetsTheTubeAtItsTangentCorner() {
        val wall = cylinder(4.0, 6.0, Frame(-Vec3.Z, Vec3.X, Vec3.Y))
        val tube = bentTube(0.0004)
        val fit = Tolerance.DEFAULT.over(tube)
        val corner = Vec3.X * 4.0
        fun volume(a: Body, b: Body): Double {
            val cut = Booleans.intersect(a, b).orThrow()
            assertEquals(1, cut.shells.size)
            assertTrue(cut.faces.none { it.surface is Plane })
            assertTrue(cut.edges.any { it.distanceTo(corner) <= Tolerance.DEFAULT.linear })
            assertEquals(emptyList(), BodyCheck.findings(cut, fit))
            return MassProperties.of(cut).volume
        }
        val expected = volume(tube, wall)
        assertTrue(expected > 0.0)
        assertEquals(expected, volume(wall, tube), Tolerance.DEFAULT.linear)
        fun pairs(count: Int): Long {
            val others = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (10.0 + 2.0 * i), "other$i") }
            val stock = Body(wall.faces + others.flatMap { it.faces })
            val before = BooleanWork.edgePairs
            assertEquals(expected, volume(tube, stock), Tolerance.DEFAULT.linear)
            return BooleanWork.edgePairs - before
        }
        val small = pairs(10)
        assertTrue(small > 0)
        assertEquals(small, pairs(1000))
    }

    @Test
    fun distantPartsAddNoRimCrossings() {
        fun pairs(count: Int): Long {
            val others = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (10.0 + 2.0 * i), "other$i") }
            val stock = Body(shaft.faces + others.flatMap { it.faces })
            val tube = bentTube(0.0004)
            val before = BooleanWork.edgePairs
            assertEquals(3, Booleans.intersect(tube, stock).orThrow().faces.size)
            return BooleanWork.edgePairs - before
        }
        val small = pairs(10)
        assertTrue(small > 0)
        assertEquals(small, pairs(1000))
    }
}
