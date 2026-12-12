package dittocad.kernel.topology

import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Where a line of constant u crosses a face's rim on a surface that repeats in u is found from the pieces whose span
 * holds the line, a turn on or not, never by weighing every piece: a cylinder's side whose rims are cut into many
 * edges weighs as many pieces as one cut into few.
 */
class RimCrossingsWorkTest {
    // The side of a cylinder whose top and bottom rims are each cut into [cuts] edges along the same circles.
    private fun side(cuts: Int): Face {
        val face = Solids.cylinder(RADIUS, HEIGHT, "c").orThrow().faces.single { it.surface is Cylinder }
        val cut = { use: Coedge ->
            val edge = use.edge
            if (edge.startVertex !== edge.endVertex) {
                listOf(use)
            } else {
                val at = (0..cuts).map { edge.start + (edge.end - edge.start) * it / cuts }
                val corners = at.dropLast(1).map { Vertex(edge.curve.point(it)) }.let { it + it.first() }
                val pieces = at.zipWithNext().mapIndexed { index, (from, to) ->
                    Edge(edge.curve, from, to, corners[index], corners[index + 1])
                }
                if (use.forward) pieces.map { Coedge(it, true) } else pieces.reversed().map { Coedge(it, false) }
            }
        }
        return Face(face.surface, face.forward, face.loops.map { loop -> Loop(loop.coedges.flatMap(cut)) }, face.name)
    }

    private fun weighed(cuts: Int): Pair<Long, List<List<Double>>> {
        val rim = side(cuts).rim
        val lines = (0 until LINES).map { 2 * PI * (it + 0.5) / LINES }
        rim.crossings(0.0)
        val before = PiecesWeighed.count
        val found = lines.map { u -> rim.crossings(u).sorted() }
        return PiecesWeighed.count - before to found
    }

    @Test
    fun aLineAcrossARepeatingSurfaceWeighsThePiecesItCrossesAlone() {
        val (few, many) = weighed(FEW) to weighed(MANY)
        few.second.forEach { assertEquals(2, it.size, "a line up the side crosses its two rims") }
        assertEquals(few.second, many.second, "the rims cross each line at the same heights")
        assertTrue(many.first <= few.first, "${many.first} pieces weighed with rims of $MANY edges, ${few.first} with $FEW")
    }

    private companion object {
        const val RADIUS = 5.0
        const val HEIGHT = 10.0
        const val FEW = 4
        const val MANY = 400
        const val LINES = 7
    }
}
