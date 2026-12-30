package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.ChamferMoves
import dittocad.kernel.construct.ChamferReads
import dittocad.kernel.construct.Chamfers
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.WedgeWork
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.renamed
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TurningChamferReadTest {
    @Test
    fun localReadingStartsTheSameStripBeforeAndAfterReadingTheBody() {
        val source = block(1.0)
        val expected = Chamfers.of(source).single().map { it.first to it.second }
        val counts = listOf(10, 1_000).map { count ->
            val extras = (1..count).flatMap { index ->
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$index", Frame.WORLD.copy(origin = Vec3.X * (-2.0 * index))).orThrow().faces
            }
            val body = Body(source.faces + extras)
            val local = body.facesBeside(checkNotNull(body.faceCalled(FaceName("box.bottom")))).reversed().toSet()
            val before = ChamferReads.faces
            val cold = Chamfers.startingAt(body, local, Tolerance.DEFAULT)
            val reads = ChamferReads.faces - before
            assertEquals(expected, cold.single().map { it.first to it.second })
            if (count == 10) {
                Chamfers.of(body)
                val warm = Chamfers.startingAt(body, local, Tolerance.DEFAULT)
                assertEquals(expected, warm.single().map { it.first to it.second })
            }
            reads
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    private fun block(size: Double, down: Double = size): Body {
        val blank = box(30.0, 20.0, 10.0)
        val side = FaceName("box.side0")
        val upright = Blends.edgesBetween(blank, side, FaceName("box.side1"))
        val rounded = Blends.fillet(blank, upright, 4.0, "round").orThrow()
        val bottom = FaceName("box.bottom")
        val foot = Blends.edgesBetween(rounded, bottom, side)
        return Blends.chamfer(rounded, foot, size, "cut", chain = true, second = down, along = setOf(bottom)).orThrow()
    }

    @Test
    fun eachStretchKeepsItsOwnRailsAndMovesTheWholeChamfer() {
        val body = block(1.0)
        val turn = body.faces.single { it.surface is Cone }.name
        val cold = assertNotNull(ChamferMoves.chamferOf(body, turn))
        val strip = Chamfers.of(body).single { cut -> cut.any { turn in it.faces } }
        assertEquals(3, strip.size)
        val part = body.renamed { FaceName("part/" + it.value) }
        val count = ChamferReads.faces
        strip.forEach { stretch ->
            val face = stretch.faces.single()
            val picked = assertNotNull(ChamferMoves.chamferOf(body, face))
            assertEquals(stretch.faces, picked.faces)
            assertEquals(stretch.first to stretch.second, picked.first to picked.second)
            assertEquals(stretch.distances, picked.distances)
            assertNull(ChamferMoves.isolatedOf(body, face, Tolerance.DEFAULT))
            val renamed = assertNotNull(ChamferMoves.chamferOf(part, FaceName("part/" + face.value)))
            assertEquals(stretch.distances, renamed.distances)
            val sides = (stretch.first + stretch.second).map { "part/" + it.value }.toSet()
            assertEquals(sides, (renamed.first + renamed.second).map { it.value }.toSet())
        }
        assertEquals(count, ChamferReads.faces)
        val moved = ChamferMoves.moved(body, cold, -0.5 / sqrt(2.0)).orThrow()
        assertEquals(checkedProperties(block(1.5)).volume, checkedProperties(moved).volume, Tolerance.DEFAULT.linear)
    }

    @Test
    fun swappingTheSetbacksOnARenamedTurnKeepsBothFlats() {
        val body = block(2.0, 1.0)
        val part = body.renamed { FaceName("part/" + it.value) }
        val pick = part.faces.single { it.surface is Cone }.name
        val read = assertNotNull(ChamferMoves.chamferOf(part, pick))
        val flipped = read.swapped()
        assertEquals(pick, flipped.turn)
        assertEquals(read.distances.second to read.distances.first, flipped.distances)
        assertEquals(3, assertNotNull(Chamfers.at(part, pick)).size)
        val moved = ChamferMoves.moved(part, flipped, read.closesAt / 4).orThrow()
        assertEquals(checkedProperties(block(1.5, 0.75)).volume, checkedProperties(moved).volume, Tolerance.DEFAULT.linear)
        assertEquals(part.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet())
    }

    @Test
    fun checkingForASingleWedgeKeepsTheSectionForItsTurn() {
        val body = block(1.0)
        val turn = body.faces.single { it.surface is Cone }.name
        val before = ChamferReads.faces
        assertNull(ChamferMoves.isolatedOf(body, turn, Tolerance.DEFAULT))
        assertNull(ChamferMoves.isolatedOf(body, turn, Tolerance.DEFAULT))
        assertEquals(1L, ChamferReads.faces - before)
        val cut = assertNotNull(ChamferMoves.chamferOf(body, turn))
        assertEquals(setOf(turn), cut.faces)
        assertEquals(3L, ChamferReads.faces - before)
    }

    @Test
    fun readingATurnChecksOnlyFacesReachedByItsSections() {
        val part = block(1.0)
        val turn = part.faces.single { it.surface is Cone }.name
        fun work(count: Int): Int {
            val others = (1..count).flatMap { i ->
                val base = Frame(Vec3.Z * (100.0 + 2.0 * i), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$i", base).orThrow().faces
            }
            val work = WedgeWork()
            val picked = assertNotNull(ChamferMoves.chamferOf(Body(part.faces + others), turn, work = work))
            assertEquals(setOf(turn), picked.faces)
            return work.faces
        }
        val small = work(10)
        assertTrue(small > 0)
        assertEquals(small, work(1000))
    }
}
