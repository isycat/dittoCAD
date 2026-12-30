package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.FilletRefit
import dittocad.kernel.check.MeasureWork
import dittocad.kernel.check.RemadeLoops
import dittocad.kernel.check.area
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DiskMeasureTest {
    private val fit = Tolerance.DEFAULT
    private val radius = 0.025
    private val top = FaceName("box.top")

    private fun counted(count: Int): Long {
        val profile = Profile.rectangle(6.0, 5.0).copy(
            holes = List(count) { i ->
                Profile.circle(radius, Vec2(1.0 + (i % 40) * 0.1, 1.0 + (i / 40) * 0.1)).outer
            },
        )
        val start = MeasureWork.disks
        val block = Solids.extrude(profile, Frame.WORLD, 4.0, "box").orThrow()
        val corner = Blends.edgesBetween(block, FaceName("box.side0"), FaceName("box.side1")).single()
        val stock = Blends.filletMade(block, listOf(corner), 1.5, "bend").orThrow()
        val wall = assertNotNull(stock.faceCalled(top))
        val arc = wall.edges.single { it.curve !is Line && !it.isClosed }
        val run = listOf(arc)
        fun full(size: Double) = Blends.filletMade(stock, run, size, "round", chain = true).orThrow()
        val first = full(0.5)
        val recipe = assertNotNull(FilletRefit(run, "round", chain = true).prepare(stock, first, 0.5, fit, requireChain = true))
        val before = MeasureWork.disks
        assertTrue(before - start >= count)
        val second = full(0.55)
        assertTrue(recipe.agrees(0.55, second))
        val made = assertNotNull(recipe.at(0.6))
        val cap = assertNotNull(made.faceCalled(top))
        val outline = Face(cap.surface, cap.forward, listOf(cap.loops.first()), top)
        assertEquals(outline.area() - PI * radius * radius * count, cap.area(), fit.linear)
        assertEquals(cap.area(), -cap.measure.area, fit.linear)
        val checked = MeasureWork.disks - before
        val expected = full(0.6)
        assertEquals(expected.properties.area, made.properties.area, fit.linear)
        assertEquals(expected.properties.volume, made.properties.volume, fit.linear)
        return checked
    }

    @Test
    fun roundingTheOutlineKeepsTheHolesThroughConfirmationAndPreview() {
        assertEquals(0L, counted(10))
        assertEquals(0L, counted(1_000))
    }

    private fun round(circle: Circle, split: Boolean = false): Loop {
        val end = Vertex(circle.point(0.0))
        if (!split) return Loop(listOf(Coedge(Edge(circle, 0.0, circle.period, end, end), true)))
        val middle = Vertex(circle.point(PI))
        return Loop(listOf(Coedge(Edge(circle, 0.0, PI, end, middle), true), Coedge(Edge(circle, PI, circle.period, middle, end), true)))
    }

    @Test
    fun diskMomentsAgreeWithTheTwoArcsInEitherDirection() {
        val frame = Frame(Vec3(1.0, 2.0, 3.0), Vec3(0.6, 0.8, 0.0), Vec3.Z)
        val plane = Plane(frame)
        val outer = round(Circle(frame, 2.0))
        val hole = Circle(frame.copy(y = -frame.y), 1.0)
        for (forward in listOf(true, false)) {
            fun face(split: Boolean): Face {
                val loops = listOf(outer, round(hole, split))
                return Face(plane, forward, if (forward) loops else loops.map(Loop::reversed), top)
            }
            val before = MeasureWork.disks
            val measured = face(false).measure
            assertEquals(1L, MeasureWork.disks - before)
            val split = face(true).measure
            assertEquals(-3 * PI, measured.area, fit.linear)
            assertEquals(split.volume, measured.volume, fit.linear)
            assertTrue(measured.moment.distanceTo(split.moment) <= fit.linear)
            assertTrue(measured.surfaceMoment.distanceTo(split.surfaceMoment) <= fit.linear)
            assertTrue(measured.facing.distanceTo(split.facing) <= fit.linear)
        }
    }

    @Test
    fun aReversedLoopOrAnOffsetWallCannotUseTheSavedSum() {
        val plane = Plane(Frame.WORLD)
        val outer = round(Circle(Frame.WORLD, 2.0))
        val hole = round(Circle(Frame.WORLD, 1.0)).reversed()
        val old = Face(plane, true, listOf(outer, hole), top)
        assertEquals(3 * PI, old.area(), fit.linear)
        val changed = RemadeLoops(old) { if (it === hole) hole.reversed() else it }
        val reversed = Face(plane, true, changed.loops, top).also(changed::carryTo)
        assertEquals(5 * PI, reversed.area(), fit.linear)
        val retained = RemadeLoops(old) { it }
        val shifted = Plane(Frame.WORLD.copy(origin = Vec3.Z * 0.125))
        val offset = Face(shifted, true, retained.loops, top).also(retained::carryTo)
        val before = MeasureWork.points
        val disks = MeasureWork.disks
        val measured = offset.measure
        assertTrue(MeasureWork.points > before)
        assertEquals(disks, MeasureWork.disks)
        val split = round(Circle(Frame.WORLD, 1.0), split = true).reversed()
        val reference = Face(shifted, true, listOf(outer, split), top).measure
        assertEquals(reference.volume, measured.volume, fit.linear)
        assertTrue(reference.moment.distanceTo(measured.moment) <= fit.linear)
    }

    @Test
    fun thinDistantAndGappedRingsRetainTheOriginalIntegrals() {
        fun original(plane: Plane, outside: Loop, inside: Loop) {
            val face = Face(plane, true, listOf(outside, inside), top)
            val measured = face.measure
            val before = MeasureWork.points
            fun single(loop: Loop) = Face(plane, true, listOf(loop), top).measure
            assertEquals(single(outside) + single(inside), measured)
            assertEquals(before, MeasureWork.points)
        }
        val outer = round(Circle(Frame.WORLD, 2.0))
        val plane = Plane(Frame.WORLD)
        original(plane, outer, round(Circle(Frame.WORLD, 2.0 - fit.linear)).reversed())
        val far = Frame(Vec3(1e7, -1e7, 0.0), Vec3(0.6, 0.8, 0.0), Vec3.Z)
        original(Plane(far), round(Circle(far, 2.0)), round(Circle(far, 1.0)).reversed())
        val circle = Circle(Frame.WORLD, 1.0)
        val moved = Vertex(circle.point(0.0) + Vec3.X * fit.linear)
        val loose = Edge(circle, 0.0, circle.period, moved, moved)
        original(plane, outer, Loop(listOf(Coedge(loose, false))))
    }
}
