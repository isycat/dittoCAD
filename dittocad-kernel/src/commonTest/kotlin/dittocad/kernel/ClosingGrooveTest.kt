package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.ClosingGroove
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.facesMeeting
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class ClosingGrooveTest {
    private fun blank(): Body {
        val section = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(2.0, 0.0), Vec2(2.0, 1.0), Vec2(1.0, 2.0), Vec2(0.0, 2.0)))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(section, Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), axis, TWO_PI, "shaft").orThrow()
    }

    private fun notched(shaft: Body): Body {
        val section = Profile.polygon(listOf(Vec2(2.2, 0.45), Vec2(2.2, 1.45), Vec2(1.7, 1.45)))
        val cutter = Solids.extrude(section, Frame(Vec3.Y * 0.1, Vec3.X, Vec3.Z), 0.2, "groove").orThrow()
        val cut = Booleans.subtract(shaft, cutter).orThrow()
        return Body(cut.faces.map { if (it.surface is Plane && it.bounds.min.z > 0.0 && it.bounds.max.z < 2.0) spline(it) else it })
    }

    private fun spline(face: Face): Face {
        val plane = face.surface as Plane
        val centre = plane.parameters(face.edges.first().midpoint)
        val span = face.bounds.min.distanceTo(face.bounds.max)
        val offsets = listOf(-span, span)
        val net = offsets.map { u -> offsets.map { v -> plane.point(Vec2(centre.x + u, centre.y + v)) } }
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        return Face(BSplineSurface(1, 1, knots, knots, net), face.forward, face.loops, face.name, face.origins)
    }

    private fun end(body: Body) = body.faces.single { it.surface is BSplineSurface && it.bounds.max.y < 0.0 }

    private fun cavity(original: Body, y: Double): Body {
        val hole = box(0.02, 0.02, 0.02, Vec3(1.96, y, 0.97), "void")
        val inward = hole.faces.map { Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name) }
        return Body(original.faces + inward)
    }

    @Test
    fun restoresTheShaftAndTaperOnlyWithinReach() {
        val shaft = blank()
        val original = notched(shaft)
        val picked = end(original)
        val groove = ClosingGroove(original, Tolerance.DEFAULT)
        assertNull(groove.moved(picked, -0.5))
        assertNull(groove.moved(picked, 0.05))
        val closed = assertNotNull(groove.moved(picked, 0.5))
        assertNear(checkedProperties(shaft).volume, checkedProperties(closed).volume)
        assertEquals(shaft.faces.size, closed.faces.size)
        assertNull(closed.faceCalled(picked.name))
        for (face in original.faces.filter { it.surface is Cylinder || it.surface is Cone }) {
            assertSame(face.surface, assertNotNull(closed.faceCalled(face.name)).surface)
        }
    }

    @Test
    fun leavesAnOccupiedGrooveAlone() {
        val original = notched(blank())
        val island = box(0.02, 0.02, 0.02, Vec3(1.96, -0.01, 0.97), "island")
        val blocked = Body(original.faces + island.faces)
        assertNull(ClosingGroove(blocked, Tolerance.DEFAULT).moved(end(original), 0.5))
    }

    @Test
    fun checksTheRemainingTravelPastTheGroove() {
        val shaft = blank()
        val original = notched(shaft)
        val picked = end(original)
        assertNear(Vec3.Y, picked.normalAt(picked.edges.first().midpoint))
        val ahead = cavity(original, 0.22)
        val behind = cavity(original, -0.24)
        assertNull(ClosingGroove(ahead, Tolerance.DEFAULT).moved(picked, 0.5))
        val closed = assertNotNull(ClosingGroove(behind, Tolerance.DEFAULT).moved(picked, 0.5))
        assertNear(checkedProperties(shaft).volume - 0.02 * 0.02 * 0.02, checkedProperties(closed).volume)
    }

    @Test
    fun onlyGrooveFacesAskForNeighbours() {
        val shaft = blank()
        val original = notched(shaft)
        val picked = end(original)
        val needed = original.faces.filter { it.surface is BSplineSurface }.sumOf { it.edges.size }
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val body = Body(original.faces + far)
            var seen = 0
            var candidates = 0
            val groove = ClosingGroove(body, Tolerance.DEFAULT, nearby = { bounds, margin ->
                body.facesMeeting(bounds, margin).also { candidates += it.size }
            }) {
                seen++
                body.facesOn(it)
            }
            val closed = assertNotNull(groove.moved(picked, 0.5))
            assertEquals(needed, seen)
            assertSame(far.last(), closed.faceCalled(far.last().name))
            assertEquals(far.size + shaft.faces.size, closed.faces.size)
            candidates
        }
        assertEquals(counts.first(), counts.last())
    }
}
