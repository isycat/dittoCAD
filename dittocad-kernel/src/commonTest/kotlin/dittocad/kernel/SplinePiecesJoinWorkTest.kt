package dittocad.kernel

import dittocad.kernel.boolean.splineWalls
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.JoiningWork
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
import kotlin.math.cos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Opening a file lays the B-spline pieces of a wall that closes on itself on the one surface they make together. Each
 * pair of B-spline faces that share an edge was tried every way either may be laid, eight each, and every one of those
 * sixteen surfaces built before its rows were compared: an eighth of reading MiniSB (2026-11-24). A way is now laid only
 * where its last row lies on the other's first, read from the nets as they are.
 */
class SplinePiecesJoinWorkTest {
    private val corners = listOf(0.0, PI).map { Vertex(Vec3(RADIUS * cos(it), 0.0, 0.0)) }
    private val tops = corners.map { Vertex(it.position + Vec3(0.0, 0.0, HEIGHT)) }
    private val bottom = Circle(Frame(Vec3(0.0, 0.0, 0.0), Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0)), RADIUS)
    private val top = Circle(Frame(Vec3(0.0, 0.0, HEIGHT), Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0)), RADIUS)
    private val sides = corners.indices.map { Edge(Line(corners[it].position, Vec3(0.0, 0.0, 1.0)), 0.0, HEIGHT, corners[it], tops[it]) }
    private val bottoms = listOf(Edge(bottom, 0.0, PI, corners[0], corners[1]), Edge(bottom, PI, 2 * PI, corners[1], corners[0]))
    private val topArcs = listOf(Edge(top, 0.0, PI, tops[0], tops[1]), Edge(top, PI, 2 * PI, tops[1], tops[0]))

    /** Half [index] of a round wall, written as a rational B-spline of two quarter circles, straight up. */
    private fun half(index: Int): Face {
        val w = sqrt(0.5)
        val around = listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0)
            .map { (x, y) -> if (index == 0) x to y else -x to -y }
        val from = 2.0 * index
        val surface = BSplineSurface(
            2,
            1,
            listOf(from, from, from, from + 1, from + 1, from + 2, from + 2, from + 2),
            listOf(0.0, 0.0, HEIGHT, HEIGHT),
            around.map { (x, y) -> listOf(Vec3(x * RADIUS, y * RADIUS, 0.0), Vec3(x * RADIUS, y * RADIUS, HEIGHT)) },
            around.indices.map { if (it % 2 == 0) listOf(1.0, 1.0) else listOf(w, w) },
        )
        val (start, end) = if (index == 0) sides[0] to sides[1] else sides[1] to sides[0]
        val loop = Loop(listOf(Coedge(bottoms[index], true), Coedge(end, true), Coedge(topArcs[index], false), Coedge(start, false)))
        return Face(surface, true, listOf(loop), FaceName("half$index"))
    }

    /** A flat cap over the wall, written as a B-spline square: a piece beside both halves that joins neither. */
    private val cap = run {
        val reach = 2 * RADIUS
        val net = listOf(-reach, reach).map { x -> listOf(-reach, reach).map { y -> Vec3(x, y, HEIGHT) } }
        val surface = BSplineSurface(1, 1, listOf(0.0, 0.0, 1.0, 1.0), listOf(0.0, 0.0, 1.0, 1.0), net)
        Face(surface, true, listOf(Loop(topArcs.map { Coedge(it, true) })), FaceName("cap"))
    }

    @Test
    fun onlyTheWaysWhoseRowsMeetAreLaid() {
        val faces = listOf(half(0), half(1), cap)
        val before = JoiningWork.laid
        val laid = splineWalls(faces, Tolerance.DEFAULT)
        val work = JoiningWork.laid - before
        assertEquals(1, laid.walls.size, "the two halves make one wall")
        assertSame(laid.faces[0].surface, laid.faces[1].surface, "both halves lie on the wall")
        assertTrue(laid.faces[0].surface in laid.walls)
        assertSame(cap, laid.faces[2], "the cap stays as it is")
        assertTrue(work <= JOINED, "laid $work surfaces to join two pieces")
    }

    private companion object {
        const val RADIUS = 20.0
        const val HEIGHT = 8.0

        /** The two pieces of the one way they join, laid each when the pair is found and again when the wall is laid. */
        const val JOINED = 4L
    }
}
