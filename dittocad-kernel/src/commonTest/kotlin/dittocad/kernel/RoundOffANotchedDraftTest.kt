package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val BOSS = 15.0
private const val HEIGHT = 20.0
private const val DRAFT = PI / 180
private const val WALL = 12.0
private const val FLOOR = -10.0
private const val ROUND = 1.0

/** How far the file leaves the notch's floor edge off its faces at its middle. */
private const val LOOSE = 0.8e-3

/**
 * A drafted boss, its top's rim rounded and notched away past a wall, written as a file writes it (Wabeco Boitier's
 * Fillet 5 resized): the wall meets the drafted side along a curve that bends by less than the file's accuracy, a
 * B-spline, and the file leaves another edge loose. The round comes off, the wall's edge running on up to the top: on
 * the curve the wall and the side meet on, not the line the B-spline nearly lies on, which is as far off the side as the
 * curve bends.
 */
class RoundOffANotchedDraftTest {
    @Test
    fun theWallsEdgeOnTheDraftRunsOnAsTheCurveItIs() {
        val filed = filed()
        assertTrue(filed.fit > Tolerance.DEFAULT.linear, "the file's notch floor is loose: ${filed.fit}")
        val bends = filed.edges.filter { it.curve is BSplineCurve && onWallAndSide(filed, it) }.maxOf(::bend)
        assertTrue(bends > Tolerance.DEFAULT.linear && bends < Tolerance.DEFAULT.over(filed).linear, "the wall's edge bends $bends")
        val round = filed.faces.filter { it.name.value.startsWith("round") }.map { it.name }.toSet()
        val off = Rounds.remove(filed, round).orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(off, listOf(filed), Tolerance.DEFAULT), "the round off")
        assertNear(notched(boss()).properties.volume, off.properties.volume, relative = 1e-7, what = "as never rounded:")
    }

    /** The boss: radius 15 at its top, z = 0, a degree of draft wider down to z = -20. */
    private fun boss(): Body = Solids.revolve(
        Profile(
            ProfileLoop.Path(
                Vec2(0.0, -HEIGHT),
                listOf(Vec2(BOSS + HEIGHT * tan(DRAFT), -HEIGHT), Vec2(BOSS, 0.0), Vec2(0.0, 0.0), Vec2(0.0, -HEIGHT)).map(Segment::LineTo),
            ),
        ),
        Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        2 * PI,
        "boss",
    ).orThrow()

    /** [body] notched away past x = 12, down to z = -10. */
    private fun notched(body: Body): Body = Booleans.subtract(body, box(20.0, 40.0, 15.0, Vec3(WALL, -20.0, FLOOR), "notch")).orThrow()

    /**
     * The boss's rim rounded, then notched: the wall's edges on the side written as B-splines, and the wall's edge on
     * the floor bowed [LOOSE] off both at its middle, as a file leaves an edge.
     */
    private fun filed(): Body {
        val boss = boss()
        val rim = boss.edges.filter { it.isClosed && abs(it.midpoint.z) < 1e-9 }
        val made = notched(Blends.fillet(boss, rim, ROUND, "round").orThrow())
        val written = made.edges.mapNotNull { edge ->
            when {
                onWallAndSide(made, edge) -> edge to written(edge)
                edge.curve is Line && abs(edge.midpoint.z - FLOOR) < 1e-9 && abs(edge.midpoint.x - WALL) < 1e-9 -> edge to bowed(edge)
                else -> null
            }
        }.toMap()
        val relooped = { loop: Loop -> Loop(loop.coedges.map { Coedge(written[it.edge] ?: it.edge, it.forward) }) }
        return Body(made.faces.map { Face(it.surface, it.forward, it.loops.map(relooped), it.name) })
    }

    /** [edge] written as a file writes it: a B-spline through points of its curve. */
    private fun written(edge: Edge): Edge =
        Edge(edge.curve.asSpline(edge.start, edge.end, Tolerance.DEFAULT.linear), edge.start, edge.end, edge.startVertex, edge.endVertex)

    /** Whether [edge] is where the notch's wall meets the boss's drafted side. */
    private fun onWallAndSide(body: Body, edge: Edge): Boolean = body.faces.filter { edge in it.edges }.map { it.surface }.let { surfaces ->
        surfaces.any { it is Cone } && surfaces.any { it is Plane && abs(it.signedDistance(Vec3(WALL, 0.0, 0.0))) < 1e-9 }
    }

    /** [edge], a line, written as a quadratic B-spline through its ends that stands [LOOSE] off it, out of the notch, at its middle. */
    private fun bowed(edge: Edge): Edge {
        val (from, to) = edge.startVertex.position to edge.endVertex.position
        val middle = (from + to) / 2.0 + Vec3(-2 * LOOSE, 0.0, -2 * LOOSE)
        return Edge(
            BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), listOf(from, middle, to)),
            0.0,
            1.0,
            edge.startVertex,
            edge.endVertex,
        )
    }

    /** How far [edge]'s middle lies off the line between its ends. */
    private fun bend(edge: Edge): Double {
        val (from, to) = edge.startVertex.position to edge.endVertex.position
        val line = Line(from, (to - from).normalized())
        return edge.midpoint.distanceTo(line.point(line.parameter(edge.midpoint)))
    }
}
