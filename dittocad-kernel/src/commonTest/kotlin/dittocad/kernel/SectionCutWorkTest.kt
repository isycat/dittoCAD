package dittocad.kernel

import dittocad.kernel.blend.Section
import dittocad.kernel.blend.SectionCut
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SectionCutWorkTest {
    private val stock = box(6.0, 5.0, 4.0)
    private val vertex = stock.edges.first().startVertex
    private val meeting = stock.edgesEnding(vertex)
    private val section = Section.Round(0.5)
    private val fit = Tolerance.DEFAULT

    private class Counted(private val faces: List<Face>) : AbstractList<Face>() {
        var reads = 0
            private set

        override val size get() = faces.size

        override fun get(index: Int): Face {
            reads++
            return faces[index]
        }
    }

    @Test
    fun preparingThreeCutsAtOneCornerUsesTheSolidsMaps() {
        assertEquals(3, meeting.size)
        fun reads(size: Int): Int {
            val others = List(size) { box(1.0, 1.0, 1.0, Vec3.X * (it + 1.0) * 10.0, "box$it") }
            val faces = Counted(others.flatMap { it.faces } + stock.faces.asReversed())
            val group = Body(faces)
            assertEquals(2, group.usesOf.getValue(meeting.first()).size)
            assertEquals(3, group.facesAt.getValue(vertex).size)
            val before = faces.reads
            assertNotNull(SectionCut.of(group, meeting, section, "rim", fit))
            return faces.reads - before
        }
        assertEquals(0, reads(10))
        assertEquals(0, reads(1_000))
    }

    @Test
    fun reversingFaceOrderAndRepeatingThePickLeavesTheSameCut() {
        val edge = meeting.first()
        val once = assertNotNull(SectionCut.of(stock, listOf(edge), section, "rim", fit)).result()
        val reversed = Body(stock.faces.asReversed())
        val twice = assertNotNull(SectionCut.of(reversed, listOf(edge, edge), section, "rim", fit)).result()
        val removed = edge.startVertex.position.distanceTo(edge.endVertex.position) * section.size * section.size * (1 - PI / 4)
        assertEquals(stock.properties.volume - removed, checkedProperties(twice).volume, fit.linear)
        assertEquals(once.properties.area, twice.properties.area, fit.linear)
        assertEquals(once.faces.map { it.name.value }.sorted(), twice.faces.map { it.name.value }.sorted())
    }
}
