package dittocad.kernel

import dittocad.kernel.geometry.ARC_PER_CHORD
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.ContactProjection
import dittocad.kernel.geometry.ContactWork
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.PIECE_BEND
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Scan
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Touch
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.Trace
import dittocad.kernel.geometry.touchingBranches
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.crossings
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TracedPipeContactTest {
    private val fit = Tolerance.DEFAULT
    private val offset = pipe()
    private val cylinder = Cylinder(Frame(Vec3.X * 3.0, Vec3.X, Vec3.Y), 2.0)

    // The equator of the sphere carries the ball from the negative y axis to the positive one.
    private fun pipe(): Pipe {
        val quarter = ceil(PI / 2 * ARC_PER_CHORD / PIECE_BEND).toInt()
        val angles = (-quarter..quarter).map { PI * it / (2 * quarter) }
        val trace = Trace(
            angles.map { Vec3(cos(it), sin(it), 0.0) * 4.0 },
            angles.map { Vec3(-sin(it), cos(it), 0.0) },
            false,
            List(angles.lastIndex) { 1.0 / 4.0 },
        )
        val plane = Plane(Frame.WORLD)
        val guide = IntersectionCurve(Sphere(Frame.WORLD, 4.0), plane, trace)
        return Pipe(guide, 1.0, plane, -PI)
    }

    // At x = 5 the two surfaces have the same normal. Each lobe crosses z = 0 again at radius 3.
    private fun lobes(): List<TouchingBranch> {
        val touch = Touch(offset, cylinder, Vec3.X * 5.0)
        val region = Aabb(Vec3(1.0, -3.0, -2.0), Vec3(6.0, 3.0, 2.0))
        return touchingBranches(Meeting(offset, cylinder), listOf(touch), region).also { assertEquals(2, it.size) }
    }

    private fun across(z: Double) = Scan(Vec3.Z * z, Vec3.Z, Vec3.X, null) { Vec3(it, 0.0, z) }

    @Test
    fun aPlaneCrossesBothLobesAndOnlyTouchesTheirTops() {
        for (branch in lobes()) {
            val from = branch.start.length
            val to = from + branch.tail.trace.lengths.last()
            for (radius in listOf(0.5, 1.5)) {
                val wall = offset.copy(radius = radius)
                val contact = ContactCurve(branch, wall)
                val edge = Edge(contact, from, to, Vertex(contact.point(from)), Vertex(contact.point(to)))
                val projection = ContactProjection(wall, branch, from, to)
                assertNotNull(projection.speed)
                assertNull(projection.along(Vec3.X))
                val before = ContactWork.rates
                val heights = contact.outermost(listOf(Vec3.Z), from, to).map { contact.point(it).z }
                assertEquals(radius, heights.max(), fit.linear)
                assertEquals(-radius, heights.min(), fit.linear)
                val turns = assertNotNull(projection.turns(Vec3.Z))
                val top = turns.maxOf { contact.point(it).z }
                assertEquals(radius, top, fit.linear)
                assertEquals(7.0 * (4.0 - radius) / 9.0, edge.crossings(across(0.0)).single(), fit.linear)
                assertEquals(2, edge.crossings(across(radius / 2)).size)
                assertTrue(edge.crossings(across(top)).isEmpty())
                assertEquals(0L, ContactWork.rates - before)
                val through = Scan(Vec3.X * 3.5, Vec3.X, Vec3.Z, null) { Vec3(3.5, 0.0, it) }
                val ends = edge.crossings(through).sorted()
                assertEquals(2, ends.size)
                assertEquals(-radius, ends.first(), fit.linear)
                assertEquals(radius, ends.last(), fit.linear)
            }
        }
    }

    @Test
    fun aDifferentGuideAndAFoldDoNotUseThePipeBound() {
        val branch = lobes().first()
        val from = branch.start.length
        val to = from + branch.tail.trace.lengths.last()
        for (wall in listOf(pipe(), offset.copy(radius = 4.0))) {
            val projection = ContactProjection(wall, branch, from, to)
            assertNull(projection.speed)
            assertNull(projection.turns(Vec3.Z))
        }
    }
}
