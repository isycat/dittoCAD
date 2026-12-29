package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.FaceRefit
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.atan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FaceRefitTest {
    private val fit = Tolerance.DEFAULT
    private val top = FaceName("box.top")
    private val sides = setOf(FaceName("box.side0"), FaceName("box.side1"))

    private fun box() = Solids.box(Vec3(6.0, 5.0, 4.0), "box").orThrow()

    private fun samePart(expected: Body, actual: Body) {
        assertEquals(expected.faces.map { it.name }, actual.faces.map { it.name })
        assertEquals(expected.properties.volume, actual.properties.volume, fit.linear)
        expected.faces.zip(actual.faces).forEach { (was, now) ->
            assertEquals(was.forward, now.forward)
            assertEquals(was.surface, now.surface)
            assertEquals(was.loops.map { it.coedges.size }, now.loops.map { it.coedges.size })
            was.edges.zip(now.edges).forEach { (a, b) ->
                assertTrue(a.midpoint.distanceTo(b.midpoint) <= fit.linear)
            }
        }
    }

    @Test
    fun eachValueUsesTheOriginalSurfaces() {
        val body = box()
        fun moved(by: Double) = Shells.moveFace(body, top, by, fit).orThrow()
        fun drafted(angle: Double) = Shells.draft(body, sides, angle, Frame.WORLD, fit).orThrow()
        val move = assertNotNull(FaceRefit.move(body, moved(0.5), top, 0.5, fit))
        val draft = assertNotNull(FaceRefit.draft(body, drafted(atan(0.1)), sides, atan(0.1), Frame.WORLD, fit))
        for (index in 1..10) {
            val value = index / 50.0
            samePart(moved(value), assertNotNull(move.at(value)))
            samePart(drafted(atan(value)), assertNotNull(draft.at(atan(value))))
        }
        assertSame(body, move.at(0.0))
        assertSame(body, draft.at(0.0))
    }

    @Test
    fun aDifferentSeedOrALostFaceEndsThePreview() {
        val body = box()
        val made = Shells.moveFace(body, top, 0.5, fit).orThrow()
        assertNull(FaceRefit.move(box(), made, top, 0.5, fit))
        assertNull(FaceRefit.move(body, made, top, 1.0, fit))
        assertNull(FaceRefit.move(body, made, sides.first(), 0.5, fit))
        val move = assertNotNull(FaceRefit.move(body, made, top, 0.5, fit))
        assertNull(move.at(-4.0))
        assertNull(move.at(-5.0))
        assertNull(move.at(Double.NaN))
        val angle = atan(0.1)
        val drafted = Shells.draft(body, sides, angle, Frame.WORLD, fit).orThrow()
        val draft = assertNotNull(FaceRefit.draft(body, drafted, sides, angle, Frame.WORLD, fit))
        assertNull(draft.at(-angle))
        assertNull(draft.at(PI / 2))
    }

    @Test
    fun aWallCannotPassThroughASealedCavity() {
        val pocket = Solids.box(Vec3(2.0, 2.0, 1.0), "pocket", Frame(Vec3(2.0, 1.0, 2.0), Vec3.X, Vec3.Y)).orThrow()
        val stock = Booleans.subtract(box(), pocket, fit).orThrow()
        val made = Shells.moveFace(stock, top, 0.5, fit).orThrow()
        val move = assertNotNull(FaceRefit.move(stock, made, top, 0.5, fit))
        assertNotNull(move.at(-0.5))
        assertNull(move.at(-1.5))
        assertNull(move.at(-2.5))
    }

    @Test
    fun unrelatedBoxesAddNoSurfacesEdgesCornersCutsOrRegionSearches() {
        val counts = listOf(10, 1_000).map { count ->
            val other = (1..count).flatMap { index ->
                val at = Frame(Vec3(10.0 * index, 0.0, 0.0), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "other$index", at).orThrow().faces
            }
            val body = Body(box().faces + other)
            val moved = Shells.moveFace(body, top, 0.5, fit).orThrow()
            val angle = atan(0.1)
            val drafted = Shells.draft(body, sides, angle, Frame.WORLD, fit).orThrow()
            val before = work()
            val move = assertNotNull(FaceRefit.move(body, moved, top, 0.5, fit))
            val draft = assertNotNull(FaceRefit.draft(body, drafted, sides, angle, Frame.WORLD, fit))
            val next = assertNotNull(move.at(0.6))
            val leaned = assertNotNull(draft.at(atan(0.12)))
            val delta = work().zip(before) { now, was -> now - was }
            assertSame(other.last(), next.faces.last())
            assertSame(other.last(), leaned.faces.last())
            assertTrue(delta.take(3).all { it > 0L })
            assertTrue(delta.drop(3).all { it == 0L })
            delta
        }
        assertEquals(counts.first(), counts.last())
    }

    private fun work() = listOf(MoveWork.surfacesRead, MoveWork.edgesRead, MoveWork.cornersRead, Booleans.runs, TracingWork.cells)
}
