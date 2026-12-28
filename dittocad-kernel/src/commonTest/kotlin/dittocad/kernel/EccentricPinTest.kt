package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.RegionTracer
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EccentricPinTest {
    private val radius = 1.5
    private val height = 9.5
    private val fit = Tolerance.DEFAULT
    private val offset = 1.1 * fit.linear
    private val extra = Vec3.Z * -1.0

    private fun plate(): Body {
        val blank = box(8.0, 8.0, height, Vec3(-4.0, -4.0, 0.0))
        val hole = cylinder(radius, height + 2.0, Frame(extra, Vec3.X, Vec3.Y), "hole")
        return Booleans.subtract(blank, hole).orThrow()
    }

    private fun pin(shift: Double, slope: Double): Body {
        val y = Vec3(0.0, 1.0, slope).normalized()
        val at = extra + Vec3(shift, shift / 50, 0.0)
        return cylinder(radius, height + 2.0, Frame(at, Vec3.X, y), "pin")
    }

    private fun checkCrescent(first: Body, second: Body) {
        val hit = Booleans.intersect(first, second).orThrow()
        assertEquals(4, hit.faces.size)
        assertTrue(hit.fit <= fit.linear, "fit ${hit.fit}")
        assertEquals(emptyList(), BodyCheck.findings(hit))
        val gap = Vec3(offset, offset / 50, 0.0).length
        val area = 2 * radius * radius * asin(gap / (2 * radius)) + gap * sqrt(radius * radius - gap * gap / 4)
        assertEquals(height * area, MassProperties.of(hit).volume, 1e-10)
    }

    @Test
    fun aSplitInnerArcStillBoundsTheSameCrescent() {
        val bore = Circle(Frame.WORLD, radius)
        val pin = Circle(Frame(Vec3.X * offset, Vec3.X, Vec3.Y), radius)
        val angle = asin(offset / (2 * radius))
        val outer = PI / 2 + angle
        val inner = PI / 2 - angle
        val bottom = Vertex(pin.point(-outer))
        val top = Vertex(pin.point(outer))
        val seam = 0.02
        val middle = Vertex(bore.point(seam))
        val rim = listOf(
            Coedge(Edge(pin, -outer, outer, bottom, top), true),
            Coedge(Edge(bore, seam, inner, middle, top), false),
            Coedge(Edge(bore, -inner, seam, bottom, middle), false),
        )
        val regions = RegionTracer(Plane(Frame.WORLD), true, fit).trace(rim, emptyList())
        assertEquals(rim, regions.single().single().coedges)
    }

    @Test
    fun aPinJustOffCentreLeavesACrescentAcrossTheSeam() {
        val plate = plate()
        val shifted = pin(offset, 0.0)
        checkCrescent(plate, shifted)
        checkCrescent(shifted, plate)
        assertTrue(Booleans.intersect(plate, pin(0.0, 0.0)).orThrow().isEmpty)
    }

    @Test
    fun aSlightAxialTiltStillClosesBothRims() {
        val plate = plate()
        val pin = pin(offset, 3e-14)
        checkCrescent(plate, pin)
        checkCrescent(pin, plate)
    }

    @Test
    fun unrelatedSolidsAddNoEdgeComparisons() {
        val pin = pin(offset, 0.0)
        fun pairs(count: Int): Long {
            val others = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (10.0 + 2.0 * i), "other$i") }
            val stock = Body(plate().faces + others.flatMap { it.faces })
            val before = BooleanWork.edgePairs
            checkCrescent(stock, pin)
            return BooleanWork.edgePairs - before
        }
        val small = pairs(10)
        assertTrue(small > 0)
        assertEquals(small, pairs(1000))
    }
}
