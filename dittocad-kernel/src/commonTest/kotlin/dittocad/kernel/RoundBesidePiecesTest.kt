package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.coincident
import dittocad.kernel.construct.bySurface
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

private const val LONG = 40.0
private const val DEEP = 10.0
private const val TALL = 10.0
private const val ROUND = 1.0
private const val SLOT = 0.2

/** How far a file bows the front's upright edges off it amid their ends: beyond the finest fit, as Spoiler's notches lie. */
private const val BOW = 2e-3

/**
 * A round along a block's front, the front cut into pieces by slots up into the round, as Spoiler's long round runs
 * along its channel's notched wall: the pieces are one side of the round, the top the other, though the file bows the
 * edges between the pieces off the front, so that each piece's edges lie off the others.
 */
class RoundBesidePiecesTest {
    private val exact: Body = run {
        val block = box(LONG, DEEP, TALL)
        val edge = block.edges.single { abs(it.midpoint.y) < 1e-9 && abs(it.midpoint.z - TALL) < 1e-9 }
        val rounded = Blends.fillet(block, listOf(edge), ROUND, "r").orThrow()
        listOf(10.0, 25.0).foldIndexed(rounded) { i, body, x ->
            Booleans.subtract(body, box(SLOT, 1.5, TALL - ROUND / 2 + 1.0, Vec3(x, -1.0, -1.0), "slot$i")).orThrow()
        }
    }

    /** [exact] with each upright straight edge of the front's pieces bowed out of the front by [BOW] amid its ends. */
    private val filed: Body = run {
        val front = exact.faces.filter { it.name.value.startsWith("box.side0") }
        val bowed = front.flatMap { it.edges }.distinct()
            .filter { it.curve is Line && abs(it.endVertex.position.z - it.startVertex.position.z) > ROUND }
            .associateWith { edge ->
                val (a, b) = edge.startVertex.position to edge.endVertex.position
                val middle = (a + b) / 2.0 - Vec3.Y * (2 * BOW)
                val bow = BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), listOf(a, middle, b))
                Edge(bow, 0.0, 1.0, edge.startVertex, edge.endVertex)
            }
        Body(
            exact.faces.map { face ->
                val loops = face.loops.map { loop -> Loop(loop.coedges.map { Coedge(bowed[it.edge] ?: it.edge, it.forward) }) }
                Face(face.surface, face.forward, loops, face.name)
            },
        )
    }

    @Test
    fun piecesOfOneSurfaceAreOneSideHoweverLooselyTheirEdgesLie() {
        val tolerance = Tolerance.DEFAULT.over(filed)
        val pieces = filed.faces.filter { it.name.value.startsWith("box.side0") }
        assertEquals(3, pieces.size, "the slots part the front in three")
        assertFalse(coincident(pieces[0], pieces[1], tolerance), "the file's bowed edges lie off the other piece")
        val top = filed.faces.single { it.name == FaceName("box.top") }
        val sides = bySurface(listOf(pieces[0], top) + pieces.drop(1), tolerance)
        assertEquals(listOf(pieces, listOf(top)), sides, "the round's two sides")
    }
}
