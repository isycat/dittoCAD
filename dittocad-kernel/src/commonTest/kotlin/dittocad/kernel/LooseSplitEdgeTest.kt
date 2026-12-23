package dittocad.kernel

import dittocad.kernel.boolean.withSplitEdgesJoined
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SIZE = 10.0

// How far off its two walls a file put the vertex splitting their edge: the door stop's, 0.3 microns.
private const val LOOSE = 3e-4

/**
 * A box whose upright edge between two walls a file wrote in two lines, split at a vertex 0.3 microns off the walls
 * where no other face meets them, as the door stop's wall foot (regression case 632: its bottom face dragged up 0.6 mm,
 * where its chamfer reached the split, and no further). Two planes meet in one line: the split is no corner, and the
 * two lines are read as the one edge, so the bottom goes up past where the split was.
 */
class LooseSplitEdgeTest {
    private val box = Solids.box(Vec3(SIZE, SIZE, SIZE), "box").orThrow()

    /** The box with its first upright edge split in two at 0.7 of its height, the split's vertex [LOOSE] off both walls. */
    private fun split(fraction: Double = 0.7): Body {
        val upright = box.edges.first { edge -> (edge.curve as? Line)?.direction?.let { abs(abs(it.z) - 1.0) < 1e-12 } == true }
        val (from, to) = upright.startVertex to upright.endVertex
        val walls = box.faces.filter { upright in it.edges }
        val off = walls.map { (it.surface as Plane).frame.z }.reduce(Vec3::plus).normalized() * LOOSE
        val middle = Vertex(from.position + (to.position - from.position) * fraction + off)
        val line = { a: Vertex, b: Vertex ->
            Edge(Line(a.position, (b.position - a.position).normalized()), 0.0, a.position.distanceTo(b.position), a, b)
        }
        val (first, second) = line(from, middle) to line(middle, to)
        return Body(
            box.faces.map { face ->
                val loops = face.loops.map { loop ->
                    Loop(
                        loop.coedges.flatMap { use ->
                            when {
                                use.edge !== upright -> listOf(use)
                                use.forward -> listOf(Coedge(first, true), Coedge(second, true))
                                else -> listOf(Coedge(second, false), Coedge(first, false))
                            }
                        },
                    )
                }
                Face(face.surface, face.forward, loops, face.name, face.origins)
            },
        )
    }

    @Test
    fun aSplitJustBeyondEitherEndKeepsBothLoopsClosed() {
        val beyond = LOOSE / SIZE
        for (fraction in listOf(-beyond, 1.0 + beyond)) {
            val read = split(fraction).withSplitEdgesJoined(Tolerance.DEFAULT)
            assertEquals(box.edges.size, read.edges.size)
            assertEquals(emptyList(), BodyCheck.findings(read))
            assertEquals(MassProperties.of(box).volume, MassProperties.of(read).volume, Tolerance.DEFAULT.linear)
        }
    }

    private fun bottom(body: Body): Face = body.faces.single { face ->
        (face.surface as? Plane)?.let { abs(it.frame.origin.z) < 1e-9 && abs(abs(it.frame.z.z) - 1.0) < 1e-12 } == true
    }

    @Test
    fun theSplitIsReadAsOneEdgeAndTheBottomGoesUpPastIt() {
        val loose = split()
        assertEquals(box.edges.size + 1, loose.edges.size, "the upright written in two")
        val read = loose.withSplitEdgesJoined(Tolerance.DEFAULT)
        assertEquals(box.edges.size, read.edges.size, "one edge again: ${read.edges.size}")
        val volume = MassProperties.of(read).volume
        val up = Shells.moveFace(read, bottom(read).name, -SIZE * 0.8).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(up).map { it.message })
        val left = volume * 0.2
        assertTrue(abs(MassProperties.of(up).volume - left) <= left * 1e-6, "pressed up 8: ${MassProperties.of(up).volume}, not $left")
    }
}
