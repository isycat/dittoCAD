package dittocad.kernel

import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.editedOn
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.strayOfMade
import dittocad.kernel.topology.withEdges
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class NewEdgeFitWorkTest {
    private val fit = Tolerance.DEFAULT
    private val size = Vec3(1.0, 1.0, 1.0)

    private fun Edge.shortBy(gap: Double) = Edge(curve, start + gap, end, startVertex, endVertex)

    private fun Body.remake(old: Edge, new: Edge): Body {
        val change = mapOf(old to (new to false))
        return carriedBody(this, facesOn(old).associateWith { listOf(it.withEdges(change)) }, emptyList())
    }

    private fun work(count: Int): Long {
        val active = Solids.box(size, "active").orThrow()
        val others = (1..count).flatMap {
            Solids.box(size, "box$it", Frame.WORLD.copy(origin = Vec3.X * (3.0 * it))).orThrow().faces
        }
        val stock = Body(active.faces + others)
        val old = active.edges.first()
        val loose = old.shortBy(100 * fit.linear)
        val imported = stock.remake(old, loose)
        val snug = old.shortBy(fit.linear / 2)
        val result = imported.remake(loose, snug)
        val touched = imported.facesOn(loose)
        val before = FaceReads.faces
        val made = imported.editedOn(touched, fit) { Outcome.Done(result) }.orThrow()
        val reads = FaceReads.faces - before
        assertSame(result, made)
        assertTrue(snug.endGap > 0.0)
        assertEquals(snug.endGap, imported.strayOfMade(made))
        return reads
    }

    @Test
    fun gaugingAnEditReadsOnlyTheFacesMadeAnew() {
        val small = work(10)
        assertTrue(small > 0)
        assertEquals(small, work(1_000))
    }

    @Test
    fun bothFacesCountAndAnOldEdgeOnANewFaceIsStillOld() {
        val stock = Solids.box(size, "stock").orThrow()
        val old = stock.edges.first()
        val fresh = old.shortBy(0.0)
        val change = mapOf(old to (fresh to false))
        val moved = stock.facesOn(old).last()
        val plane = moved.surface as Plane
        val frame = plane.frame
        val shifted = Plane(frame.copy(origin = frame.origin + frame.z * (100 * fit.linear)))
        val remade = stock.facesOn(old).associateWith { face ->
            val same = face.withEdges(change)
            listOf(if (face === moved) Face(shifted, same.forward, same.loops, same.name) else same)
        }
        val made = carriedBody(stock, remade, emptyList())
        val expected = made.strayBy.maxOf { (edge, stray) -> if (stock.holds(edge)) 0.0 else stray }
        assertTrue(expected > fresh.endGap)
        assertEquals(expected, stock.strayOfMade(made))
        val changed = Face(shifted, moved.forward, moved.loops, moved.name)
        val kept = carriedBody(stock, mapOf(moved to listOf(changed)), emptyList())
        assertTrue(kept.fit > fit.linear)
        assertEquals(0.0, stock.strayOfMade(kept))
    }
}
