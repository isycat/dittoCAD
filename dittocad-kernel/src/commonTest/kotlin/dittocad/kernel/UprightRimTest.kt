package dittocad.kernel

import dittocad.kernel.blend.BlendCorner
import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.UprightRim
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UprightRimTest {
    private val fit = Tolerance.DEFAULT
    private val top = FaceName("box.top")
    private val column = box(40.0, 30.0, 20.0).let { stock ->
        val sides = stock.edges.filter { it.startVertex.position.z != it.endVertex.position.z }
        Blends.fillet(stock, sides, 2.0, "upright").orThrow()
    }
    private val edges = column.faceCalled(top)!!.edges

    private fun rounded(mode: BlendCorner) = Blends.fillet(column, edges, 3.0, "rim", corner = mode).orThrow()

    private fun beveled(mode: BlendCorner) =
        Blends.chamfer(column, edges, 4.0, "rim", second = 1.0, along = setOf(top), corner = mode).orThrow()

    @Test
    fun restoringTheRimGivesBackTheUprightsAtTheirOriginalHeight() {
        for (corner in BlendCorner.entries) {
            for (made in listOf(rounded(corner), beveled(corner))) {
                val read = assertNotNull(UprightRim.read(made, made.faceCalled(top)!!, fit))
                assertEquals(corner, read.corner)
                assertEquals(if (read.fillet) 3.0 else 4.0, read.size, fit.linear)
                assertEquals(if (read.fillet) 3.0 else 1.0, read.second, fit.linear)
                val bare = assertNotNull(read.removed(made, fit))
                assertEquals(emptyList(), BodyCheck.findings(bare))
                assertEquals(column.properties.volume, bare.properties.volume, 1e-8)
                assertEquals(column.faces.map { it.name }.toSet(), bare.faces.map { it.name }.toSet())
            }
        }
    }

    @Test
    fun aDifferentInteriorWithTheSameBoundaryIsNotAnEvenCorner() {
        val made = rounded(BlendCorner.EVEN)
        val corner = made.faces.first { it.surface is BSplineSurface }
        val patch = corner.surface as BSplineSurface
        val net = patch.net.mapIndexed { i, row ->
            row.mapIndexed { j, pole -> if (i == 1 && j == 1) pole + Vec3.Z * 0.1 else pole }
        }
        val other = Face(patch.copy(net = net), corner.forward, corner.loops, corner.name)
        val body = carriedBody(made, mapOf(corner to listOf(other)), emptyList())
        assertNull(UprightRim.read(body, body.faceCalled(top)!!, fit))
    }

    private fun visits(made: Body, count: Int): Int {
        val far = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (60.0 + 2.0 * i), "other$i") }
        val stock = Body(made.faces + far.flatMap { it.faces })
        var reads = 0
        val read = UprightRim.read(stock, stock.faceCalled(top)!!, fit) { edge ->
            stock.facesOn(edge).also { reads += it.size }
        }
        assertEquals(BlendCorner.EVEN, assertNotNull(read).corner)
        return reads
    }

    @Test
    fun theRimReadsOnlyItsOwnSupports() {
        val made = beveled(BlendCorner.EVEN)
        val small = visits(made, 10)
        assertTrue(small > 0)
        assertEquals(small, visits(made, 1000))
    }
}
