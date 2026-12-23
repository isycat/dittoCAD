package dittocad.kernel

import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertEquals

/** Two halves of a rectangle that meet along one edge, the far side of one drawn [LOOSE] off the plane as a file draws it. */
class LooseFacesJoinTest {
    private fun edge(from: Vertex, to: Vertex): Edge {
        val span = to.position - from.position
        return Edge(Line(from.position, span.normalized()), 0.0, span.length, from, to)
    }

    /** The halves, the second on its plane [off] the first's. */
    private fun halves(off: Double): List<Face> {
        val (a, b, c, d) = listOf(Vec3.ZERO, Vec3(1.0, 0.0, 0.0), Vec3(1.0, 1.0, 0.0), Vec3(0.0, 1.0, 0.0)).map(::Vertex)
        val (e, f) = listOf(Vec3(2.0, 0.0, LOOSE), Vec3(2.0, 1.0, LOOSE)).map(::Vertex)
        val shared = edge(b, c)
        val near = Loop(listOf(Coedge(edge(a, b), true), Coedge(shared, true), Coedge(edge(c, d), true), Coedge(edge(d, a), true)))
        val far = Loop(listOf(Coedge(edge(b, e), true), Coedge(edge(e, f), true), Coedge(edge(f, c), true), Coedge(shared, false)))
        fun plane(z: Double) = Plane(Frame.fromZ(Vec3.Z * z, Vec3.Z))
        return listOf(Face(plane(0.0), true, listOf(near), FaceName("near")), Face(plane(off), true, listOf(far), FaceName("far")))
    }

    private fun joined(off: Double, bySurface: Boolean): Int =
        Simplifier(Tolerance.DEFAULT, bySurface = bySurface).mergeFaces(halves(off)).size

    @Test
    fun aFaceCarriedOnJoinsTheWallWhoseSurfaceItHas() = assertEquals(1, joined(0.0, bySurface = true))

    @Test
    fun facesOfTwoSurfacesStayApart() = assertEquals(2, joined(LOOSE, bySurface = true))

    @Test
    fun aFilesOwnFacesStayAsItDrewThem() = assertEquals(2, joined(0.0, bySurface = false))

    private companion object {
        const val LOOSE = 1e-5
    }
}
