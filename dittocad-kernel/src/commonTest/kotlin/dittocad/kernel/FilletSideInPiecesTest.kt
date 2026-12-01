package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.written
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
import kotlin.test.assertNotNull

private const val CORNER = 5.0
private const val ROUND = 1.0
private const val LENGTH = 30.0
private const val WIDTH = 20.0
private const val HEIGHT = 10.0

/**
 * A fillet whose side runs along two edges, as a file parts an edge where it had a vertex: a block's top rim rounded
 * round a rounded upright corner, the edge one of its rounds runs along parted in two. The round is read with both
 * pieces of that side, is one chain with the rounds it runs on into, and comes off whole, the block sharp along its top
 * again: where it turns round the upright, its side bending; and where a file wrote it as a B-spline.
 */
class FilletSideInPiecesTest {
    private val rounded: Body = run {
        val block = box(LENGTH, WIDTH, HEIGHT)
        val upright = block.edges.single { edge ->
            listOf(edge.startVertex, edge.endVertex).all { abs(it.position.x - LENGTH) < 1e-9 && abs(it.position.y - WIDTH) < 1e-9 }
        }
        val corner = Blends.fillet(block, listOf(upright), CORNER, "v").orThrow()
        val top = corner.faces.single { face -> (face.surface as? Plane)?.let { face.bounds.min.z > HEIGHT - 1e-9 } == true }
        val rim = top.edges.filter { edge -> edge.midpoint.x > LENGTH - CORNER - 1e-9 && edge.midpoint.y > WIDTH - CORNER - 1e-9 }
            .ifEmpty { error("no rim") } + top.edges.filter { edge ->
            val m = edge.midpoint
            abs(m.y - WIDTH) < 1e-9 || abs(m.x - LENGTH) < 1e-9
        }
        Blends.fillet(corner, rim.distinct(), ROUND, "t").orThrow()
    }

    private val turn: Face = rounded.faces.single { it.surface is Torus }

    private val upright: Face = rounded.faces.single { (it.surface as? Cylinder)?.radius?.let { r -> abs(r - CORNER) < 1e-9 } == true }

    /** The round along the block's top edge at y = [WIDTH], between the top and side1. */
    private val alongX: Face = rounded.faces.single { it.name.value == "t[box.side1|box.top]" }

    private val side: Face = rounded.faces.single { it.name.value == "box.side1" }

    private val top: Face = rounded.faces.single { it.name.value == "box.top" }

    /** [rounded] with the edge between [turn] and [upright] parted in two halfway along, as a file parts an edge where it had a vertex. */
    private val turnParted: Body = parted(rounded, turn, upright)

    /** [rounded] with [alongX] written as a B-spline, as a file writes a fillet, and its edge on [side] parted in two halfway along. */
    private val alongParted: Body = run {
        val cylinder = alongX.surface as Cylinder
        val along = alongX.edges.flatMap { listOf(it.startVertex, it.endVertex) }.map {
            (it.position - cylinder.frame.origin) dot
                cylinder.frame.z
        }
        val written = cylinder.written(alongX.bounds.center, along.min() - 1.0, along.max() + 1.0, alongX.forward)
        parted(Body(rounded.faces.map { if (it === alongX) Face(written, true, it.loops, it.name) else it }), alongX, side)
    }

    private fun parted(body: Body, round: Face, beside: Face): Body {
        val named = { face: Face -> body.faces.single { it.name == face.name } }
        val rail = named(round).edges.single { it in named(beside).edges }
        val middle = (rail.start + rail.end) / 2.0
        val at = Vertex(rail.curve.point(middle))
        val pieces = Edge(rail.curve, rail.start, middle, rail.startVertex, at) to Edge(rail.curve, middle, rail.end, at, rail.endVertex)
        val loops = { face: Face ->
            face.loops.map { loop ->
                Loop(
                    loop.coedges.flatMap { use ->
                        when {
                            use.edge !== rail -> listOf(use)
                            use.forward -> listOf(Coedge(pieces.first, true), Coedge(pieces.second, true))
                            else -> listOf(Coedge(pieces.second, false), Coedge(pieces.first, false))
                        }
                    },
                )
            }
        }
        return Body(body.faces.map { Face(it.surface, it.forward, loops(it), it.name) })
    }

    private val sharpVolume: Double = LENGTH * WIDTH * HEIGHT - (CORNER * CORNER - PI * CORNER * CORNER / 4.0) * HEIGHT

    private val rimChain: Set<FaceName> = rounded.faces.filter { it.name.value.startsWith("t[") }.mapTo(HashSet()) { it.name }

    /**
     * The side parted is the one on the top, which the round's loop runs the other way along its edge: the face across
     * the other side takes the two pieces in the order the round's loop runs them. Taken end to start, the face's loop
     * did not close, as the Wabeco turntable's round over its bore, parted along a seam, would not come off.
     */
    @Test
    fun aRoundOfATurnWhoseSideOnTheTopRunsAlongTwoEdgesComesOffWhole() {
        val sharp = Rounds.remove(parted(rounded, turn, top), setOf(turn.name)).orThrow()
        assertNear(sharpVolume, checkedProperties(sharp).volume, 1e-9, "the block sharp along its top")
    }

    @Test
    fun aRoundWhoseSideOnTheTopRunsAlongTwoEdgesComesOffWhole() {
        val sharp = Rounds.remove(parted(rounded, alongX, top), setOf(alongX.name)).orThrow()
        assertNear(sharpVolume, checkedProperties(sharp).volume, 1e-9, "the block sharp along its top")
    }

    @Test
    fun aRoundOfATurnWhoseSideRunsAlongTwoEdgesComesOffWhole() {
        val sharp = Rounds.remove(turnParted, setOf(turn.name)).orThrow()
        assertNear(sharpVolume, checkedProperties(sharp).volume, 1e-9, "the block sharp along its top")
    }

    @Test
    fun aFilesFilletWhoseSideRunsAlongTwoEdgesIsReadWithBoth() {
        val round = assertNotNull(Rounds.withSwept(alongParted).firstOrNull { it.face == alongX.name }, "the written round is a fillet")
        assertEquals(setOf(side.name), listOf(round.sides.first, round.sides.second).single { side.name in it }, "the side it runs into")
        assertEquals(3, round.rails.size, "the rail on the top and the two pieces of the one on the side")
        assertEquals(rimChain, round.chain, "its chain")
    }

    @Test
    fun aFilesFilletWhoseSideRunsAlongTwoEdgesComesOffWhole() {
        val sharp = Rounds.remove(alongParted, setOf(alongX.name)).orThrow()
        assertNear(sharpVolume, checkedProperties(sharp).volume, 1e-9, "the block sharp along its top")
    }
}
