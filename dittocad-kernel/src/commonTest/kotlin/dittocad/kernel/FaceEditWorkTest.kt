package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.FilletRefit
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.facesMeasured
import dittocad.kernel.construct.FaceEditWork
import dittocad.kernel.construct.FaceRefit
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import kotlin.math.atan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FaceEditWorkTest {
    private val fit = Tolerance.DEFAULT

    private fun work() = listOf(FaceReads.faces, MoveWork.surfacesRead, facesMeasured, Booleans.runs, TracingWork.cells)

    @Test
    fun decidingAgainstAProofReadsNoFaces() {
        val stock = Solids.box(Vec3(6.0, 5.0, 4.0), "box").orThrow()
        val top = FaceName("box.top")
        val sides = setOf(FaceName("box.side0"), FaceName("box.side1"))
        listOf(10, 1_000).forEach { count ->
            val other = (1..count).flatMap { index ->
                val at = Frame(Vec3(10.0 * index, 0.0, 0.0), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "other$index", at).orThrow().faces
            }
            val body = Body(stock.faces + other)
            fun simple(full: () -> Body) {
                val start = FaceEditWork()
                val made = full()
                val before = work()
                assertFalse(start.warrantsProof(body, made))
                assertEquals(before, work())
                assertSame(other.last(), made.faceCalled(other.last().name))
            }
            simple { Shells.moveFace(body, top, 0.5, fit).orThrow() }
            simple { Shells.shiftFace(body, top, Vec3.Z * 0.5, fit).orThrow() }
            simple { Shells.draft(body, sides, atan(0.1), Frame.WORLD, fit).orThrow() }
        }
    }

    @Test
    fun aDirectRunGainsFacesWithoutNeedingAProof() {
        val box = Solids.box(Vec3(6.0, 5.0, 4.0), "box").orThrow()
        val corner = Blends.edgesBetween(box, FaceName("box.side0"), FaceName("box.side1"))
        val stock = Blends.filletMade(box, corner, 1.5, "bend").orThrow()
        val top = FaceName("box.top")
        val arc = assertNotNull(stock.faceCalled(top)).edges.single { it.curve !is Line }
        val sides = listOf("box.side0", "box.side1").flatMap { Blends.edgesBetween(stock, top, FaceName(it)) }
        for (chain in listOf(false, true)) {
            val edges = if (chain) listOf(arc) else listOf(arc) + sides
            val start = FaceEditWork()
            val made = Blends.filletMade(stock, edges, 0.5, "round", chain = chain, resized = !chain).orThrow()
            val before = work()
            assertFalse(start.rebuiltOrTraced())
            assertEquals(before, work())
            assertEquals(stock.faces.size + 3, made.faces.size)
            assertTrue(made.properties.volume < stock.properties.volume)
        }
    }

    @Test
    fun aRoundPastABevelNeedsTheCutOnlyForTheFirstTwoRadii() {
        val outline = Profile.polygon(
            listOf(Vec2(0.0, 0.0), Vec2(5.8, 0.0), Vec2(6.0, 0.2), Vec2(6.0, 5.0), Vec2(0.0, 5.0)),
        )
        val stock = Solids.extrude(outline, Frame.WORLD, 4.0, "box").orThrow()
        val edges = Blends.edgesBetween(stock, FaceName("box.side0"), FaceName("box.top"))
        fun full(radius: Double): Body {
            val before = Booleans.runs
            val start = FaceEditWork()
            val made = Blends.filletMade(stock, edges, radius, "round").orThrow()
            assertTrue(start.rebuiltOrTraced())
            assertEquals(1L, Booleans.runs - before)
            return made
        }
        val recipe = assertNotNull(FilletRefit(edges, "round").prepare(stock, full(0.5), 0.5, fit))
        assertTrue(recipe.agrees(0.55, full(0.55)))
        val before = Booleans.runs
        val shown = assertNotNull(recipe.at(0.6))
        assertEquals(before, Booleans.runs)
        val expected = full(0.6)
        assertEquals(expected.properties.volume, checkedProperties(shown).volume, fit.linear)
        assertEquals(expected.properties.area, shown.properties.area, fit.linear)
        assertEquals(expected.faces.map { it.name to it.origins }, shown.faces.map { it.name to it.origins })
    }

    @Test
    fun aStepThatDisappearsCanStillBeCheckedAndReused() {
        val outline = Profile.polygon(
            listOf(Vec2(0.0, 0.0), Vec2(6.0, 0.0), Vec2(6.0, 3.0), Vec2(4.0, 3.0), Vec2(4.0, 5.0), Vec2(0.0, 5.0)),
        )
        val stock = Solids.extrude(outline, Frame.WORLD, 3.0, "angle").orThrow()
        val wall = FaceName("angle.side1")
        fun full(by: Double) = Shells.shiftFace(stock, wall, Vec3.X * by, fit).orThrow()
        val start = FaceEditWork()
        val first = full(-2.25)
        assertTrue(start.warrantsProof(stock, first))
        val recipe = assertNotNull(FaceRefit.shift(stock, first, wall, -2.25, fit))
        val second = FaceEditWork()
        val next = full(-2.5)
        assertTrue(second.warrantsProof(stock, next))
        assertTrue(recipe.agrees(-2.5, next))
        val before = Booleans.runs
        val shown = assertNotNull(recipe.at(-2.75))
        assertEquals(before, Booleans.runs)
        val expected = full(-2.75)
        assertEquals(expected.properties.volume, shown.properties.volume, fit.linear)
        assertEquals(expected.faces.map { it.name to it.origins }, shown.faces.map { it.name to it.origins })
        assertEquals(expected.vertices.map { it.position }.toSet(), shown.vertices.map { it.position }.toSet())
    }
}
