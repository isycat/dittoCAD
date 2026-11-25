package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val ROUND = 2.0
private const val LENGTH = 5.0

/** How far round its end arc a file left one end of the round's rail on a side: the line then leans round the round, on it. */
private const val SLID = 4e-4

/**
 * A file's straight rail along a cylinder round that leans a little round it, its end slid along the round's end arc
 * as a file leaves a corner: it lies on the round all along as nearly as the corner lies on its faces, and is read as a
 * rail of it, the round with it (Voron toolhead, round 425 along face 439).
 */
class LeaningRailTest {
    private val rounded: Body = run {
        val block = box(LENGTH, 20.0, 10.0)
        val top = block.edges.single { edge ->
            listOf(edge.startVertex, edge.endVertex).all { abs(it.position.y - 20.0) < 1e-9 && abs(it.position.z - 10.0) < 1e-9 }
        }
        Blends.fillet(block, listOf(top), ROUND, "r").orThrow()
    }

    private val round: Face = rounded.faces.single { it.surface is Cylinder }

    /** [rounded] with the end at x = [LENGTH] of the round's rail on its side slid [SLID] round its end arc, toward the top. */
    private val file: Body = run {
        val side = rounded.faces.single { it.name.value == "box.side2" }
        val rail = round.edges.single { it in side.edges }
        val end = listOf(rail.startVertex, rail.endVertex).single { abs(it.position.x - LENGTH) < 1e-9 }
        val axis = (round.surface as Cylinder).frame
        val centre = axis.origin + axis.z * ((end.position - axis.origin) dot axis.z)
        val out = (end.position - centre).normalized()
        val turned = SLID / ROUND
        val slid = Vertex(centre + (out * cos(turned) + Vec3(0.0, 0.0, 1.0) * sin(turned)) * ROUND)
        val moved = rounded.edges.filter { it.startVertex === end || it.endVertex === end }.associateWith { edge ->
            val (from, to) = (if (edge.startVertex === end) slid else edge.startVertex) to
                (if (edge.endVertex === end) slid else edge.endVertex)
            when (val curve = edge.curve) {
                is Line -> (to.position - from.position).let { way ->
                    Edge(Line(from.position, way.normalized()), 0.0, way.length, from, to)
                }
                is Circle -> {
                    val near = { t: Double, was: Double -> t + 2 * PI * round((was - t) / (2 * PI)) }
                    val (start, stop) = curve.parameter(from.position) to curve.parameter(to.position)
                    Edge(curve, near(start, edge.start), near(stop, edge.end), from, to)
                }
                else -> error("an edge at the corner of a kind not looked for")
            }
        }
        Body(
            rounded.faces.map { face ->
                Face(
                    face.surface,
                    face.forward,
                    face.loops.map { loop ->
                        Loop(loop.coedges.map { Coedge(moved[it.edge] ?: it.edge, it.forward) })
                    },
                    face.name,
                )
            },
        )
    }

    @Test
    fun aRailThatLeansRoundTheRoundItLiesOnIsReadAsOne() {
        val rail = file.faces.single { it.name == round.name }.edges.single { edge ->
            file.faces.any { it.name.value == "box.side2" && edge in it.edges }
        }
        val lean = 1.0 - abs((rail.curve as Line).direction dot Vec3.X)
        assertTrue(lean > 1e-9, "the rail leans off the round's axis, by $lean")
        val read = assertNotNull(Rounds.of(file).firstOrNull { it.face == round.name }, "the round is read as one")
        assertNear(ROUND, read.radius, 1e-9, "its radius")
        assertEquals(2, read.rails.size, "its rails")
    }
}
