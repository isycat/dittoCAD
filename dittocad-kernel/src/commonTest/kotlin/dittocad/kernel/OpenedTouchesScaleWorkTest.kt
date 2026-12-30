package dittocad.kernel

import dittocad.kernel.construct.OpenedTouches
import dittocad.kernel.construct.OpenedTouchesWork
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Line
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpenedTouchesScaleWorkTest {
    private fun bodyWithExtraBoxes(extraCount: Int): Pair<Body, Set<FaceName>> {
        val faces = ArrayList<Face>((extraCount + 1) * 6)
        val main = Solids.box(Vec3(4.0, 4.0, 4.0), "main", Frame.WORLD, Tolerance.DEFAULT).orFail()
        faces += main.faces
        for (i in 1..extraCount) {
            val frame = Frame(Vec3(i * 10.0, 0.0, 0.0), Vec3.X, Vec3.Y)
            faces += Solids.box(Vec3(2.0, 2.0, 2.0), "extra$i", frame, Tolerance.DEFAULT).orFail().faces
        }
        val body = Body(faces)
        // Warm cached topology maps before measuring OpenedTouches itself.
        body.facesOf
        body.facesAt
        return body to setOf(main.faces.first().name)
    }

    private fun bodyWithPinchedCorner(extraCount: Int): Pair<Body, Set<FaceName>> {
        // Two coplanar triangles meeting at shared vertex vMid on a wall, bordered by moving face "first" and fixed face "second".
        val vMid = Vertex(Vec3(0.0, 0.0, 0.0))
        val vA = Vertex(Vec3(-2.0, 1.0, 0.0))
        val vB = Vertex(Vec3(-2.0, -1.0, 0.0))
        val vC = Vertex(Vec3(2.0, -1.0, 0.0))
        val vD = Vertex(Vec3(2.0, 1.0, 0.0))
        fun seg(a: Vertex, b: Vertex) =
            Edge(Line(a.position, (b.position - a.position).normalized()), 0.0, a.position.distanceTo(b.position), a, b)
        val e1 = seg(vA, vMid)
        val e2 = seg(vMid, vC)
        val e3 = seg(vC, vD)
        val e4 = seg(vD, vMid)
        val e5 = seg(vMid, vB)
        val e6 = seg(vB, vA)
        val wallLoop = Loop(listOf(e1, e2, e3, e4, e5, e6).map { Coedge(it, true) })
        val wall = Face(Plane(Frame.WORLD), true, listOf(wallLoop), FaceName("wall"))
        val first = Face(
            Plane(Frame.fromZ(Vec3.ZERO, Vec3.Y)),
            true,
            listOf(Loop(listOf(Coedge(e5, false), Coedge(e1, false), Coedge(e6, false)))),
            FaceName("first"),
        )
        val second = Face(
            Plane(Frame.fromZ(Vec3.ZERO, -Vec3.Y)),
            true,
            listOf(Loop(listOf(Coedge(e2, false), Coedge(e4, false), Coedge(e3, false)))),
            FaceName("second"),
        )
        val faces = ArrayList<Face>(3 + extraCount * 6)
        faces += listOf(wall, first, second)
        for (i in 1..extraCount) {
            val frame = Frame(Vec3(i * 10.0, 20.0, 0.0), Vec3.X, Vec3.Y)
            faces += Solids.box(Vec3(2.0, 2.0, 2.0), "extra$i", frame, Tolerance.DEFAULT).orFail().faces
        }
        val body = Body(faces)
        body.facesOf
        body.facesAt
        return body to setOf(first.name)
    }

    @Test
    fun vertexChecksStayConstantFromTenToThousandUnrelatedShells() {
        val (small, smallMoving) = bodyWithExtraBoxes(10)
        val (large, largeMoving) = bodyWithExtraBoxes(1_000)

        val smallBefore = OpenedTouchesWork.verticesChecked
        assertNull(OpenedTouches.of(small, smallMoving))
        val smallChecks = OpenedTouchesWork.verticesChecked - smallBefore

        val largeBefore = OpenedTouchesWork.verticesChecked
        assertNull(OpenedTouches.of(large, largeMoving))
        val largeChecks = OpenedTouchesWork.verticesChecked - largeBefore

        assertTrue(smallChecks > 0L)
        assertEquals(smallChecks, largeChecks, "Expected constant vertex checks across 10 vs 1,000 unrelated shells")
    }

    @Test
    fun pinchedCornerSplitsIntoTwoLoopsWithConstantWork() {
        val (small, smallMoving) = bodyWithPinchedCorner(10)
        val (large, largeMoving) = bodyWithPinchedCorner(1_000)

        val smallBefore = OpenedTouchesWork.verticesChecked
        val smallOpened = OpenedTouches.of(small, smallMoving)
        val smallChecks = OpenedTouchesWork.verticesChecked - smallBefore

        val largeBefore = OpenedTouchesWork.verticesChecked
        val largeOpened = OpenedTouches.of(large, largeMoving)
        val largeChecks = OpenedTouchesWork.verticesChecked - largeBefore

        assertNotNull(smallOpened)
        assertNotNull(largeOpened)
        assertEquals(2, smallOpened.body.faceCalled(FaceName("wall"))?.loops?.size)
        assertEquals(2, largeOpened.body.faceCalled(FaceName("wall"))?.loops?.size)
        assertEquals(small.faces.size, smallOpened.body.faces.size)
        assertEquals(large.faces.size, largeOpened.body.faces.size)
        assertEquals(smallChecks, largeChecks)
    }
}
