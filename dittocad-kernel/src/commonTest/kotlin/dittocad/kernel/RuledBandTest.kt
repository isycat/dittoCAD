package dittocad.kernel

import dittocad.kernel.boolean.RegionTracer
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.PiecesWeighed
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RuledBandTest {
    private fun ring(circle: Circle, forward: Boolean): Loop {
        val corner = Vertex(circle.point(0.0))
        val edge = Edge(circle, 0.0, 2 * PI, corner, corner)
        return Loop(listOf(Coedge(edge, forward)))
    }

    private val inner = Circle(Frame.WORLD, 1.0)
    private val outer = Circle(Frame(Vec3.Z, Vec3.X, Vec3.Y), 5.0)
    private val wall = Face(
        Ruled(inner, outer),
        true,
        listOf(ring(inner, true), ring(outer, false)),
        FaceName("wall"),
    )

    private fun checkBand(face: Face) {
        val rim = face.loops.flatMap(Loop::coedges)
        val bands = RegionTracer(face.surface, face.forward, Tolerance.DEFAULT).trace(rim, emptyList())
        assertEquals(2, bands.single().size)
        assertEquals(rim.toSet(), bands.single().flatMap(Loop::coedges).toSet())
    }

    @Test
    fun aWideBandDoesNotIncludeTheFarSideOfItsRings() {
        checkBand(wall)
        val mirror = Transform.reflection(Vec3.ZERO, Vec3.X)
        checkBand(Body(listOf(wall)).transformed(mirror).faces.single())
    }

    @Test
    fun onlyTheSelectedBandIsMeasured() {
        fun work(count: Int): Long {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3.Z * (3.0 + 2 * it), "far$it") }
            val stock = Body(listOf(wall) + others.flatMap { it.faces })
            val before = PiecesWeighed.count
            checkBand(stock.faceCalled(wall.name)!!)
            return PiecesWeighed.count - before
        }
        val small = work(10)
        assertTrue(small > 0)
        assertEquals(small, work(1_000))
    }
}
