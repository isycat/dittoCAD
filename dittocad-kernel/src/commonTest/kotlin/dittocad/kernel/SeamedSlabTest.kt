package dittocad.kernel

import dittocad.kernel.construct.FaceSlabs
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SeamedSlabTest {
    private val axis = Frame(Vec3.ZERO, Vec3.X, Vec3.Y)
    private val slabs = FaceSlabs(0.5, Tolerance.DEFAULT)

    private fun ring(height: Double, forward: Boolean): Coedge {
        val circle = Circle(axis.copy(origin = Vec3.Z * height), 3.0)
        val start = Vertex(circle.point(0.0))
        return Coedge(Edge(circle, 0.0, 2 * PI, start, start), forward)
    }

    private fun wall(pieces: Int, opposed: Boolean = true): Face {
        val low = ring(0.0, true)
        val high = ring(4.0, false)
        val ends = listOf(low.startVertex) + (1 until pieces).map { Vertex(Vec3(3.0, 0.0, 4.0 * it / pieces)) } + high.startVertex
        val up = ends.zipWithNext { a, b -> Coedge(Edge(Line(a.position, Vec3.Z), 0.0, a.position.distanceTo(b.position), a, b), true) }
        val down = up.asReversed().map { if (opposed) it.reversed() else it }
        val loops = if (pieces == 0) listOf(Loop(listOf(low)), Loop(listOf(high))) else listOf(Loop(listOf(low) + up + high + down))
        return Face(Cylinder(axis, 3.0), true, loops, FaceName("wall"))
    }

    @Test
    fun aSplitSeamLeavesNoWallInTheSlab() {
        val reference = slabs.of(wall(0), "plain")
        for (pieces in listOf(1, 10, 1000)) {
            val result = slabs.of(wall(pieces), "cut")
            assertEquals(reference.faces.size, result.faces.size)
            assertEquals(reference.edges.size, result.edges.size)
            assertNear(PI * (3.0 * 3.0 - 2.5 * 2.5) * 4.0, checkedProperties(result).volume)
        }
    }

    @Test
    fun repeatedUsesInOneDirectionDoNotCancel() {
        assertNull(outcomeOf { slabs.of(wall(1, opposed = false), "cut") }.orNull())
    }
}
