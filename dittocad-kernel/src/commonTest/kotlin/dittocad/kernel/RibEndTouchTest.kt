package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val ROUND = 0.3
private const val SMALLER = 0.2
private const val OUT = 0.05
private const val AT = 5.0
private const val END = 7.8

/**
 * A rib exactly twice the round's radius wide, left between two slots in a plate, its top flush with the plate's and
 * the slots' rims rounded: the rib's two rounds are one half cylinder. The slots end together at one end of the rib,
 * where the plate's top touches the half cylinder at a corner alone; at the other they end apart, and the plate's top
 * runs along the half cylinder's crest between them (Voron toolhead, face 411 and plate face 465). Taken off, the
 * rounds leave the rib's top a strip of the plate's top from the one end to the other.
 */
class RibEndTouchTest {
    /** The plate, its slots' rims rounded, its faces named as a file names them. */
    private val plate: Body = run {
        val slots = listOf(box(4.0, 1.7, 2.0, Vec3(3.0, 0.3, -1.0), "a"), box(3.5, 1.7, 2.0, Vec3(3.5, -2.0, -1.0), "b"))
        val cut = slots.fold(box(10.0, 8.0, 2.0, Vec3(0.0, -4.0, -2.0), "plate")) { body, slot -> Booleans.subtract(body, slot).orThrow() }
        val rims = cut.edges.filter { edge ->
            listOf(edge.startVertex, edge.endVertex).all { abs(it.position.z) < 1e-9 } && abs(edge.midpoint.y) < 3.0 &&
                edge.midpoint.x in 2.0..8.0
        }
        val rounded = Blends.fillet(cut, rims, ROUND, "rim").orThrow()
        Body(rounded.faces.mapIndexed { at, face -> Face(face.surface, face.forward, withoutSlit(face.loops), FaceName("face$at")) })
    }

    /**
     * [loops] with an edge two of them run along, one each way, taken out and the two run as one: the plate's top
     * along the half cylinder's crest, which a file does not write, the top touching the crest there and no more.
     */
    private fun withoutSlit(loops: List<Loop>): List<Loop> {
        val slit = loops.flatMap { loop -> loop.coedges.map { it.edge } }.groupingBy { it }.eachCount().filterValues { it == 2 }.keys
            .firstOrNull() ?: return loops
        val (one, other) = loops.filter { loop -> loop.coedges.any { it.edge === slit } }
        return loops.filter { it !== one && it !== other } + Loop(after(one, slit) + after(other, slit))
    }

    private fun after(loop: Loop, edge: Edge) = loop.coedges.indexOfFirst { it.edge === edge }.let { at ->
        (1 until loop.coedges.size).map { loop.coedges[(at + it) % loop.coedges.size] }
    }

    /** The half cylinder over the rib. */
    private val crest: Face = plate.faces.single { face ->
        (face.surface as? Cylinder)?.let { abs(abs(it.frame.z.x) - 1.0) < 1e-9 && abs(it.frame.origin.y) < 1e-9 } == true
    }

    @Test
    fun theRibsRoundsMadeSmallerLeaveItsTopBetweenThem() {
        checkedProperties(plate)
        val smaller = Rounds.resize(plate, setOf(crest.name), SMALLER).orThrow()
        checkedProperties(smaller)
        val alongRib = smaller.faces.mapNotNull { it.surface as? Cylinder }.filter {
            abs(abs(it.frame.z.x) - 1.0) < 1e-9 &&
                abs(it.frame.origin.y) < ROUND
        }
        val wall = ROUND - SMALLER
        assertEquals(2, alongRib.size, "a round along each of the rib's walls: ${alongRib.map { it.frame.origin }}")
        assertTrue(
            listOf(-wall, wall).all { y -> alongRib.any { abs(it.frame.origin.y - y) < 1e-9 && abs(it.radius - SMALLER) < 1e-12 } },
            "each round of the smaller radius, its axis that far in from its wall: ${alongRib.map { it.frame.origin to it.radius }}",
        )
    }

    /**
     * [plate] with the half cylinder parted across the rib at [AT], as a file writes a rib's round in pieces, the piece
     * reaching the corner the plate's top touches written as a B-spline: that piece has no side of its own across the
     * rib's top (Voron toolhead, faces 327, 335 and 336 beside 435).
     */
    private val inPieces: Body = run {
        val cylinder = crest.surface as Cylinder
        val rails = crest.edges.filter { edge ->
            edge.curve is Line &&
                listOf(edge.startVertex, edge.endVertex).map { it.position.x }.let { xs -> xs.min() < AT && xs.max() > AT }
        }
        val parts = rails.associateWith { edge ->
            Vertex(edge.curve.point(edge.curve.parameter(Vec3(AT, edge.midpoint.y, edge.midpoint.z))))
        }
        val halves = rails.associateWith { edge ->
            val at = parts.getValue(edge)
            val t = edge.curve.parameter(at.position)
            Edge(edge.curve, edge.start, t, edge.startVertex, at) to Edge(edge.curve, t, edge.end, at, edge.endVertex)
        }
        val (left, right) = parts.values.sortedByDescending { it.position.y }
        val across = Edge(Circle(Frame(Vec3(AT, 0.0, -ROUND), Vec3.Y, Vec3.Z), ROUND), 0.0, PI, left, right)
        val parted = { face: Face ->
            face.loops.map { loop ->
                Loop(
                    loop.coedges.flatMap { use ->
                        halves[use.edge]?.let { (a, b) ->
                            if (use.forward) listOf(Coedge(a, true), Coedge(b, true)) else listOf(Coedge(b, false), Coedge(a, false))
                        }
                            ?: listOf(use)
                    },
                )
            }
        }
        val loop = parted(crest).single().coedges
        val run = { from: Vertex, to: Vertex ->
            val start = loop.indexOfFirst { it.startVertex === from }
            generateSequence(start) { (it + 1) % loop.size }.map(loop::get).takeWhile { it.startVertex !== to }.toList()
        }
        val near = run(left, right) + Coedge(across, false)
        val far = run(right, left) + Coedge(across, true)
        val (low, high) = listOf(near, far).sortedBy { uses -> uses.sumOf { it.edge.midpoint.x } / uses.size }
        val written = cylinder.written(
            Vec3(AT + 1.0, 0.0, 0.0),
            AT - cylinder.frame.origin.x - 1.0,
            END - cylinder.frame.origin.x,
            crest.forward,
        )
        Body(
            plate.faces.flatMap { face ->
                if (face === crest) {
                    listOf(
                        Face(cylinder, face.forward, listOf(Loop(low)), face.name),
                        Face(written, face.forward, listOf(Loop(high)), FaceName("crest")),
                    )
                } else {
                    listOf(Face(face.surface, face.forward, parted(face), face.name))
                }
            },
        )
    }

    @Test
    fun aRibsRoundInPiecesMadeSmallerLeavesItsTopBetweenThem() {
        checkedProperties(inPieces)
        listOf(crest.name, FaceName("crest")).forEach { piece ->
            val smaller = Rounds.resize(inPieces, setOf(piece), SMALLER).orThrow()
            checkedProperties(smaller)
            val alongRib = smaller.faces.mapNotNull { it.surface as? Cylinder }.filter {
                abs(abs(it.frame.z.x) - 1.0) < 1e-9 &&
                    abs(it.frame.origin.y) < ROUND
            }
            assertTrue(
                alongRib.isNotEmpty() && alongRib.all {
                    abs(it.radius - SMALLER) < 1e-12
                },
                "$piece resized: ${alongRib.map { it.radius }}",
            )
        }
    }

    @Test
    fun theHalfCylinderMovedInIsAValidSolid() {
        val moved = Shells.moveFace(plate, crest.name, OUT).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message })
    }
}
