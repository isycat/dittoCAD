package dittocad.kernel

import dittocad.kernel.construct.SweptSlabs
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SlabEndsWorkTest {
    private class Rows(private val rows: List<List<Vec3>>) : AbstractList<List<Vec3>>() {
        var reads = 0
            private set

        override val size get() = rows.size

        override fun get(index: Int): List<Vec3> {
            reads++
            return rows[index]
        }
    }

    private fun Face.rows(): Rows {
        val (a, b, c, d) = loops.single().coedges.map { it.startVertex.position }
        return Rows(listOf(listOf(a, d), listOf(b, c)))
    }

    private fun Face.asSpline(net: Rows): Face {
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        return Face(BSplineSurface(1, 1, knots, knots, net), true, loops, name, origins)
    }

    private fun reads(others: List<Face>, planes: Int): Int {
        val block = box(6.0, 5.0, 4.0)
        val top = checkNotNull(block.faceCalled(FaceName("box.top")))
        val net = top.rows()
        val sides = block.facesBeside(top).drop(planes)
        val faces = block.faces.map { face ->
            when (face) {
                top -> face.asSpline(net)
                in sides -> face.asSpline(face.rows())
                else -> face
            }
        }
        val body = Body(faces + others)
        val fit = Tolerance.DEFAULT.over(body)
        val before = net.reads
        var moves = 0
        val made = SweptSlabs.moved(body, top.name, fit) {
            moves++
            null
        }
        assertNull(made)
        assertEquals(if (planes == 4) 1 else 0, moves)
        return net.reads - before
    }

    @Test
    fun aWallWithFewerThanTwoFlatNeighboursNeedsNoSweepSearch() {
        val searches = listOf(10, 1_000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "other$it").faces }
            assertEquals(0, reads(others, 0))
            assertEquals(0, reads(others, 1))
            reads(others, 4)
        }
        assertTrue(searches.first() > 0)
        assertEquals(searches.first(), searches.last())
    }
}
