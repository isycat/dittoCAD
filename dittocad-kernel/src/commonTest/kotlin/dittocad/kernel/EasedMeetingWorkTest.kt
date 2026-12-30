package dittocad.kernel

import dittocad.kernel.blend.Ease
import dittocad.kernel.blend.EasedStretch
import dittocad.kernel.blend.Lay
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.along
import dittocad.kernel.boolean.EasedMeetings
import dittocad.kernel.boolean.FaceCells
import dittocad.kernel.boolean.FaceValue
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.FacePair
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Meet
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.Wanted
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

class EasedMeetingWorkTest {
    private val fit = Tolerance.DEFAULT
    private val block = box(8.0, 8.0, 8.0)
    private val edge = block.edges.single { it.midpoint.y == 0.0 && it.midpoint.z == 0.0 }
    private val sides = block.facesOn(edge).let { it.first() to it.last() }

    private fun canal(end: Double = 0.5): Face {
        val corner = edge.startVertex
        val round = Section.Round(1.0)
        val stretch = EasedStretch(edge, corner, sides, round, Ease(1.0, end, 8.0), Lay(Vec3.Y + Vec3.Z, 0.0, true))
        val a = Vertex(stretch.onPlane.point(stretch.start))
        val b = Vertex(stretch.onSide.point(stretch.start))
        val c = Vertex(stretch.onPlane.point(stretch.end))
        val d = Vertex(stretch.onSide.point(stretch.end))
        return stretch.face(
            along(stretch.onPlane, a, c, corner.position),
            along(stretch.onSide, b, d, corner.position),
            listOf(stretch.sectionAt(stretch.start, a, b), stretch.sectionAt(stretch.end, c, d)),
            FaceName("canal"),
        )
    }

    private val x = if (edge.startVertex.position.x == 0.0) 1.0 else 7.0
    private val region = Aabb(Vec3(x - 0.1, -0.1, -0.1), Vec3(x + 0.1, 1.1, 1.1))
    private fun cut(width: Double) = box(x, width, width, name = "cut")
    private fun wall(body: Body) = body.faces.single { face -> face.edges.all { it.midpoint.x == x } }

    private fun meet(a: Face, b: Face, tolerance: Tolerance = fit): List<IntersectionCurve> {
        val pair = FacePair(FaceValue(a), FaceValue(b))
        val ask = Meet(a.surface, b.surface, tolerance, region, fit.linear, pair)
        val cells = FaceCells(tolerance) { tolerance.linear }
        val curves = EasedMeetings(tolerance, emptyMap()).meeting(ask, a, b, null) {
            intersect(ask, Wanted(pair, cells.holdsNone(a, b))) { true }
        }
        val found = assertIs<SurfaceIntersection.Curves>(curves).curves
        assertTrue(found.isNotEmpty())
        return found.map { assertIs<IntersectionCurve>(it) }
    }

    private fun counted() = listOf(TracingWork.meetings, TracingWork.cells, TracingWork.walkSteps, FaceReads.faces)

    private fun repeated(count: Int): List<Long> {
        val cutter = cut(2.0)
        val clip = wall(cutter)
        val distant = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3(10.0 * it, 0.0, 0.0), "box$it").faces }
        val body = Body(cutter.faces + distant)
        val first = canal()
        val second = canal()
        forgetLately()
        val original = meet(first, checkNotNull(body.faceNamed(clip.name)))
        val before = counted()
        val again = meet(second, checkNotNull(body.faceNamed(clip.name)), fit.copy(beside = fit.linear))
        val work = counted().zip(before) { now, then -> now - then }
        assertNotSame(first.surface, second.surface)
        assertEquals(original.size, again.size)
        original.zip(again).forEach { (old, new) ->
            assertTrue(new.first === second.surface || new.second === second.surface)
            assertEquals(old.knots, new.knots)
            assertEquals(old.point(old.knots.last() / 2), new.point(new.knots.last() / 2))
        }
        return work
    }

    @Test
    fun aRebuiltCanalKeepsItsTraceOnItsOwnSurface() {
        val small = repeated(10)
        assertEquals(listOf(0L, 0L, 0L), small.take(3))
        assertEquals(small, repeated(1000))
    }

    @Test
    fun aRebuiltCanalKeepsBothEndsOfItsTouchingBranches() {
        val out = -(Vec3.Y + Vec3.Z).normalized()
        val point = edge.startVertex.position + Vec3.Y + Vec3.Z + out
        val frame = Frame(point - out * 2.0 - (Vec3.X cross out) * 2.0, Vec3.X, out)
        val wall = cylinder(2.0, 4.0, frame).faces.single { it.surface is Cylinder }
        val room = Vec3(0.25, 0.25, 0.25)
        fun branches(face: Face): List<TouchingBranch> {
            val pair = FacePair(FaceValue(face), FaceValue(wall))
            val ask = Meet(face.surface, wall.surface, fit, Aabb(point - room, point + room), fit.linear, pair)
            val hits = EasedMeetings(fit, emptyMap()).meeting(ask, face, wall, null) { intersect(ask, null) { true } }
            return assertIs<SurfaceIntersection.Curves>(hits).curves.map { assertIs<TouchingBranch>(it) }
        }
        forgetLately()
        val original = branches(canal())
        assertTrue(original.isNotEmpty())
        val face = canal()
        val before = counted()
        val again = branches(face)
        assertEquals(before.take(3), counted().take(3))
        assertEquals(original.size, again.size)
        original.zip(again).forEach { (old, new) ->
            assertTrue(new.first === face.surface || new.second === face.surface)
            assertEquals(old.start.direction, new.start.direction)
            assertEquals(old.point(old.start.length / 2), new.point(new.start.length / 2))
            assertEquals(old.point(old.span), new.point(new.span))
        }
    }

    @Test
    fun aDifferentTrimLawOrResolutionRequiresItsOwnTrace() {
        forgetLately()
        val clip = wall(cut(2.0))
        meet(canal(), clip)
        val before = TracingWork.meetings
        meet(canal(), wall(cut(3.0)))
        meet(canal(0.6), clip)
        meet(canal(), clip, fit.copy(linear = 2 * fit.linear))
        assertEquals(3L, TracingWork.meetings - before)
    }
}
