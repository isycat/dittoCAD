package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet round the foot of a boss's rounded corner, whose uprights a file wrote a few microns round the corner from the
 * lines where the round touches the walls, so the foot's edges meet there at a fraction of a degree. The fillet ends where
 * the wall cuts it, from the line on, and its contact runs on to the line from the file's corner.
 */
class FilletEndsAtALooseCornerTest {
    private val boss: Body = Booleans.union(
        box(PLATE, PLATE, THICK, Vec3(0.0, 0.0, -THICK), "p"),
        box(BOSS, BOSS, HIGH, Vec3(AT, AT, 0.0), "b"),
    ).orThrow()

    private val rounded: Body = Blends.fillet(boss, boss.edges.filter { isUpright(it, AT + BOSS, AT + BOSS) }, ROUND, "r").orThrow()

    private fun isUpright(edge: Edge, x: Double, y: Double): Boolean =
        listOf(edge.startVertex.position, edge.endVertex.position).all { abs(it.x - x) < NEAR && abs(it.y - y) < NEAR }

    private fun footOf(body: Body): Edge = body.edges.single { it.curve is Circle && abs(it.midpoint.z) < NEAR }

    /** [body] with the uprights either side of its round written [LOOSE] round the round, and [OFF] off it, from where it touches the walls. */
    private fun loosened(body: Body): Body {
        val centre = AT + BOSS - ROUND
        val uprights = body.edges.filter { isUpright(it, AT + BOSS, centre) || isUpright(it, centre, AT + BOSS) }
        assertEquals(2, uprights.size)
        val moved = uprights.flatMap { listOf(it.startVertex, it.endVertex) }.associateWith { corner ->
            val along = if (corner.position.y - centre < NEAR) LOOSE else PI / 2 - LOOSE
            Vertex(Vec3(centre + (ROUND + OFF) * cos(along), centre + (ROUND + OFF) * sin(along), corner.position.z))
        }
        val renewed = body.edges.filter { it.startVertex in moved || it.endVertex in moved }.associateWith { edge ->
            val (start, end) = listOf(edge.startVertex, edge.endVertex).map { moved[it] ?: it }
            val line = edge.curve as? Line
            val curve = if (edge in uprights) Line(start.position, checkNotNull(line).direction) else edge.curve
            val near = { corner: Vertex, was: Double ->
                curve.parameter(corner.position).let { if (curve is Circle) wrapped(it, was - PI, TWO_PI) else it }
            }
            Edge(curve, near(start, edge.start), near(end, edge.end), start, end)
        }
        // One edge far from the round as far off its faces as a file may leave it: how loosely the whole solid is held.
        val far = body.edges.single { abs(it.midpoint.x) < NEAR && abs(it.midpoint.z + THICK) < NEAR }
        val line = far.curve as Line
        val off = Edge(Line(line.origin + Vec3.Z * FIT, line.direction), far.start, far.end, far.startVertex, far.endVertex)
        val laid = renewed + (far to off)
        val retraced = { loop: Loop -> Loop(loop.coedges.map { use -> laid[use.edge]?.let { Coedge(it, use.forward) } ?: use }) }
        return Body(body.faces.map { Face(it.surface, it.forward, it.loops.map(retraced), it.name, it.origins) })
    }

    @Test
    fun aFilletEndsOnTheWallThatTouchesItsRoundAtALooselyWrittenLine() {
        val loose = loosened(rounded)
        val filleted = Blends.fillet(loose, listOf(footOf(loose)), RADIUS, "f").orThrow()
        assertEquals(loose.faces.size + 1, filleted.faces.size)
        assertTrue(BodyCheck.newFindings(filleted, listOf(loose), Tolerance.DEFAULT.over(loose)).isEmpty())
        // Every corner lies on its edges as nearly as the file laid them, the fillet's own end no further off.
        assertTrue(filleted.edges.maxOf { it.endGap } <= LOOSEST_FIT)
        // The fillet's cross section carried round the corner, and past the round's ends to where the walls cut it.
        val swept = MassProperties.of(filleted).volume - MassProperties.of(loose).volume
        val section = RADIUS * RADIUS * (1 - PI / 4)
        assertTrue(swept > section * ROUND * PI / 2, "$swept added")
        assertTrue(swept < section * (ROUND + RADIUS) * PI, "$swept added")
    }

    private companion object {
        const val PLATE = 30.0
        const val THICK = 4.0
        const val BOSS = 14.0
        const val AT = 8.0
        const val HIGH = 6.0
        const val ROUND = 2.0
        const val RADIUS = 0.5

        /** How far round the round, in radians, a file's upright stands from the line where the round touches the wall. */
        const val LOOSE = 0.0028

        /** How far off the round it stands: as little as a file's edge does. */
        const val OFF = 1e-5

        /** How far a file's edges may lie off their faces, within a micron. */
        const val FIT = 9e-4
        const val NEAR = 1e-6
    }
}
