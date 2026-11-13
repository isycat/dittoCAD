package dittocad.exchange.step

import dittocad.kernel.check.area
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

private const val PARTED = 0.875

/** Above the origin, the plate faces away from it, and is written as the outside of a solid. */
private const val LIFTED = 3.0

/**
 * A rim written as one B-spline that ends where it starts, parted in two edges at that point and seven eighths of the
 * way round, as a writer parts the mouth of a hole. The point is at both ends of the curve, and the edge that runs up
 * to it is the last eighth: read as coming down from the curve's start, it ran the other seven eighths, the wrong way
 * round (the mouth of a tapped hole in a public heat block file, whose two faces could not be meshed).
 */
class ClosedSplineEdgeTest {
    private val rim = run {
        val corners = listOf(
            4.0 to 0.0, 4.0 to 3.0, 0.0 to 3.0, -4.0 to 3.0, -4.0 to 0.0, -4.0 to -3.0, 0.0 to -3.0, 4.0 to -3.0,
            4.0 to 0.0,
        )
        val pieces = corners.size - 2
        val knots = List(2) { 0.0 } + (0..pieces).map { it.toDouble() / pieces } + List(2) { 1.0 }
        BSplineCurve(2, knots, corners.map { (x, y) -> Vec3(x, y, LIFTED) })
    }

    private val plate: Face = run {
        val (join, parting) = Vertex(rim.point(0.0)) to Vertex(rim.point(PARTED))
        val loop = Loop(listOf(Coedge(Edge(rim, 0.0, PARTED, join, parting), true), Coedge(Edge(rim, PARTED, 1.0, parting, join), true)))
        Face(Plane(Frame.WORLD.copy(origin = Vec3.Z * LIFTED)), true, listOf(loop), FaceName("plate"))
    }

    @Test
    fun theEdgeUpToTheRimsJoinIsReadAsItsLastEighth() {
        val written = StepExport.write("plate", listOf(StepSolid("plate", Body(listOf(plate)))), "2026-11-13T00:00:00")
        val read = StepImport.read(written).single().body.faces.single()
        val spans = read.edges.map { abs(it.end - it.start) }.sorted()
        assertTrue(abs(spans[0] - (1.0 - PARTED)) <= 1e-9 && abs(spans[1] - PARTED) <= 1e-9, "the edges run $spans of the rim")
        assertTrue(abs(read.area() - plate.area()) <= plate.area() * 1e-9, "the plate measures ${read.area()}, written ${plate.area()}")
    }
}
