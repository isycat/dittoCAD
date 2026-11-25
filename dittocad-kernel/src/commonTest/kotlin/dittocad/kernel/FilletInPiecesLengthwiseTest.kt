package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.written
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

private const val ROUND = 2.0

/**
 * A file's fillet written in two pieces parted lengthwise along a line of it, each piece its own B-spline and running
 * into one of the faces it rounds, both ending on the ball where the fillet meets two others: each piece is read as the
 * fillet between those two faces, one chain with the rest (Voron toolhead, rib end faces 335 and 336).
 */
class FilletInPiecesLengthwiseTest {
    private val block: Body = run {
        val block = box(30.0, 20.0, 10.0)
        val corner = block.vertices.maxBy { it.position.x + it.position.y + it.position.z }
        Blends.fillet(block, block.edges.filter { it.startVertex === corner || it.endVertex === corner }, ROUND, "r").orThrow()
    }

    /** The round along x, between the block's top and its side at y = 20. */
    private val alongX: Face = block.faces.single { abs((it.surface as? Cylinder)?.frame?.z?.x ?: 0.0) > 0.5 }

    private val other = FaceName(alongX.name.value + "+")

    /** [block] with [alongX] parted along the line halfway round it, each piece written as a B-spline of its own. */
    private val file: Body = run {
        val cylinder = alongX.surface as Cylinder
        val axis = cylinder.frame.z
        val ends = alongX.edges.filter { it.curve is Circle }
        val halves = ends.associateWith { end ->
            val middle = (end.start + end.end) / 2.0
            val at = Vertex(end.curve.point(middle))
            Triple(at, Edge(end.curve, end.start, middle, end.startVertex, at), Edge(end.curve, middle, end.end, at, end.endVertex))
        }
        val parted = { face: Face ->
            face.loops.map { loop ->
                Loop(
                    loop.coedges.flatMap { use ->
                        val half = halves[use.edge]
                        when {
                            half == null -> listOf(use)
                            use.forward -> listOf(Coedge(half.second, true), Coedge(half.third, true))
                            else -> listOf(Coedge(half.third, false), Coedge(half.second, false))
                        }
                    },
                )
            }
        }
        val (p, q) = halves.values.map { it.first }
        val seam = (q.position - p.position).let { way -> Edge(Line(p.position, way.normalized()), 0.0, way.length, p, q) }
        val loop = parted(alongX).single().coedges
        val atP = loop.indexOfFirst { it.endVertex === p }
        val atQ = loop.indexOfFirst { it.endVertex === q }
        val run = { from: Int, to: Int ->
            generateSequence((from + 1) % loop.size) {
                (it + 1) % loop.size
            }.takeWhile { it != (to + 1) % loop.size }.map(loop::get).toList()
        }
        val one = run(atP, atQ) + Coedge(seam, false)
        val two = run(atQ, atP) + Coedge(seam, true)
        val along = alongX.edges.flatMap { listOf(it.startVertex, it.endVertex) }.map { (it.position - cylinder.frame.origin) dot axis }
        val written = { reach: Double -> cylinder.written(alongX.bounds.center, along.min() - reach, along.max() + reach, alongX.forward) }
        Body(
            block.faces.flatMap { face ->
                if (face === alongX) {
                    listOf(Face(written(1.0), true, listOf(Loop(one)), face.name), Face(written(2.0), true, listOf(Loop(two)), other))
                } else {
                    listOf(Face(face.surface, face.forward, parted(face), face.name))
                }
            },
        )
    }

    @Test
    fun eachPieceOfAFilletPartedLengthwiseIsTheFilletBetweenItsTwoFaces() {
        checkedProperties(file)
        val rounds = Rounds.withSwept(file)
        val chain = block.faces.filter { it.surface is Cylinder || it.surface is Sphere }.mapTo(HashSet()) { it.name } + other
        val sides = setOf(setOf(FaceName("box.top")), setOf(FaceName("box.side2")))
        listOf(alongX.name, other).forEach { piece ->
            val round = assertNotNull(rounds.firstOrNull { it.face == piece }, "$piece is a round")
            assertEquals(sides, setOf(round.sides.first, round.sides.second), "$piece's sides")
            assertEquals(chain, round.chain, "$piece's chain")
        }
    }
}
