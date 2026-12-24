package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertEquals

/** This body with every edge remade by [pieces], one or more edges run one after the other from its start to its end. */
internal fun Body.refiled(pieces: (Edge) -> List<Edge>): Body {
    val made = edges.associateWith(pieces)
    val use = { use: Coedge -> made.getValue(use.edge).map { Coedge(it, use.forward) }.let { if (use.forward) it else it.reversed() } }
    return Body(
        faces.map { face ->
            Face(face.surface, face.forward, face.loops.map { Loop(it.coedges.flatMap(use)) }, face.name, face.origins)
        },
    )
}

/** The volume of this solid, sound at a file's own accuracy, which its edges may keep to and no nearer. */
internal fun Body.volumeAsFiled(): Double {
    assertEquals(emptyList(), BodyCheck.findings(this, Tolerance(LOOSEST_FIT)).map { it.message }, "the check")
    return properties.volume
}

/**
 * Fillets along edges as files write them: in pieces, and along curves fitted to where the faces meet, which run in
 * directions a little off from the edge's own. The faces say where such an edge goes; a fillet along it is the one along
 * the edge written exactly (an engine housing's walls of the reference RC buggy file, whose fillets were refused).
 */
class FilletAlongFiledEdgesTest {
    private val box = Solids.box(Vec3(SIZE, SIZE, SIZE), "box").orThrow()

    private fun upright(body: Body) = body.edges.filter { edge ->
        listOf(edge.startVertex, edge.endVertex).all { it.position.x < NEAR && it.position.y < NEAR }
    }

    private val rounded = checkedProperties(Blends.fillet(box, upright(box), ROUND, "round").orThrow()).volume

    /** The box with one upright edge in two, split [short] of its end at a corner [LOOSE] off both walls. */
    private fun split(short: Double): Body {
        val whole = upright(box).single()
        return box.refiled { edge ->
            if (edge !== whole) return@refiled listOf(edge)
            val (from, to) = edge.startVertex to edge.endVertex
            val ahead = (to.position - from.position).normalized()
            val corner = Vertex(to.position - ahead * short + Vec3(LOOSE, LOOSE, 0.0))
            listOf(line(from, corner), line(corner, to))
        }
    }

    private fun line(from: Vertex, to: Vertex) =
        Edge(Line(from.position, (to.position - from.position).normalized()), 0.0, from.position.distanceTo(to.position), from, to)

    @Test
    fun anEdgeInAPieceAndAShortStubIsFilletedAsOne() {
        for (short in listOf(0.05, 0.5, SIZE / 2)) {
            val filed = split(short)
            val pieces = upright(filed)
            assertEquals(2, pieces.size, "pieces")
            pieces.forEach { picked ->
                val made = Blends.fillet(filed, listOf(picked), ROUND, "round", chain = true).orThrow()
                assertNear(rounded, made.volumeAsFiled(), 1e-5, "split $short short, one piece picked:")
            }
        }
    }

    private companion object {
        const val SIZE = 10.0
        const val ROUND = 1.0
        const val NEAR = 1e-2

        /** How far off its faces the split's corner lies, within the micron a file's edge may stray. */
        const val LOOSE = 5e-4
    }
}
