package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

private const val BOSS = 25.0
private const val DEEP = 20.0
private const val SIDE_FROM = -36.0
private const val SIDE_TO = -16.0
private const val SIDE_END = 15.0
private const val CREASE = -30.32
private const val SLOPE = 0.017
private const val END_ROUND = 1.0
private const val DRAFT = PI / 180

/** Boitier's 0.7 rim round, resized to 0.6, 1.01 and 1.4 times. */
private val RADII = listOf(0.42, 0.707, 0.98)

/**
 * A boss's rim round running into a low step (Wabeco Boitier's Fillet 5 resized): a side boss joins the boss flush with
 * its top, but past a slanting line its top is a facet falling away a degree or so, so the boss's wall stands up out of
 * it a little, from nothing where the line meets the rim to a few tenths at the side boss's end, whose edge with the
 * facet is rounded. The rim's round runs on down the step and ends where the facet cuts it, a long shallow curve, as
 * where the boss's whole rim is rounded first and the side boss joined on after.
 */
class RimRoundIntoAStepTest {
    /** The boss: radius 25 at its top, z = 0, [draft] wider down to z = -20. */
    private fun boss(draft: Double): Body = Solids.revolve(
        Profile(
            ProfileLoop.Path(
                Vec2(0.0, -DEEP),
                listOf(Vec2(BOSS + DEEP * tan(draft), -DEEP), Vec2(BOSS, 0.0), Vec2(0.0, 0.0), Vec2(0.0, -DEEP)).map(Segment::LineTo),
            ),
        ),
        Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        2 * PI,
        "boss",
    ).orThrow()

    /** The side boss, its top cut to the facet past the slanting line x + y = -30.32, and to z = 0 everywhere. */
    private fun side(): Body {
        val block = box(SIDE_TO - SIDE_FROM, 2 * SIDE_END, DEEP + 1.0, Vec3(SIDE_FROM, -SIDE_END, -DEEP), "side")
        // The facet holds the slanting line on z = 0 and falls SLOPE for each unit along x and along y towards -x, -y.
        val along = Vec3(1.0, -1.0, 0.0).normalized()
        val up = Vec3(1.0, 1.0, 2 * SLOPE).normalized()
        val origin = Vec3(CREASE / 2, CREASE / 2, 0.0)
        val big = 80.0
        val above = Solids.extrude(
            Profile.polygon(listOf(Vec2(-big, -big), Vec2(big, -big), Vec2(big, big), Vec2(-big, big))),
            Frame(origin, along, up),
            5.0,
            "facet",
        ).orThrow()
        return Booleans.subtract(block, above).orThrow()
    }

    /** Everything above z = 0 taken off [body]. */
    private fun topped(body: Body): Body = Booleans.subtract(body, box(120.0, 120.0, 5.0, Vec3(-60.0, -60.0, 0.0), "top")).orThrow()

    /** [body] with the edge between the facet and the side boss's end at y = -15 rounded. */
    private fun endRounded(body: Body): Body {
        val end = body.edges.single { edge ->
            val faces = body.faces.filter { edge in it.edges }
            faces.size == 2 && faces.all { it.surface is Plane } && edge.curve is Line &&
                abs(edge.midpoint.y + SIDE_END) < 1e-9 && edge.midpoint.z < -1e-6 && edge.midpoint.z > -1.0
        }
        return Blends.fillet(body, listOf(end), END_ROUND, "end").orThrow()
    }

    /** The rim's edge: the boss's top circle, where the wall stands above what is round it. */
    private fun rim(body: Body): Edge = body.edges.single { edge ->
        val out = edge.midpoint.let { sqrt(it.x * it.x + it.y * it.y) }
        edge.curve is Circle && abs(edge.midpoint.z) < 1e-9 && abs(out - BOSS) < 1e-6
    }

    /**
     * [body] with the side boss's far end's edge with the top written as a file writes the meeting of a drafted end with
     * the top: a B-spline that runs only between the edge's ends.
     */
    private fun filedEnd(body: Body): Body {
        val end = body.edges.single { edge ->
            edge.curve is Line && abs(edge.midpoint.z) < 1e-9 && abs(edge.midpoint.y - SIDE_END) < 1e-9
        }
        val spline = end.curve.asSpline(end.start, end.end, Tolerance.DEFAULT.linear)
        val filed = Edge(spline, end.start, end.end, end.startVertex, end.endVertex)
        val relooped = { loop: Loop -> Loop(loop.coedges.map { if (it.edge === end) Coedge(filed, it.forward) else it }) }
        return Body(body.faces.map { Face(it.surface, it.forward, it.loops.map(relooped), it.name) })
    }

    /** The step, its rim rounded at [radius]: sound, and of the volume of the boss rounded whole with the side boss joined on after. */
    private fun assertRounds(step: Body, radius: Double, draft: Double = DRAFT) {
        val filleted = Blends.fillet(step, listOf(rim(step)), radius, "round").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted), "a sound solid at $radius")
        val whole = boss(draft).let { b -> Blends.fillet(b, listOf(rim(b)), radius, "round").orThrow() }
        val first = Booleans.union(whole, endRounded(topped(side()))).orThrow()
        assertNear(first.properties.volume, filleted.properties.volume, relative = 1e-9, what = "volume at $radius:")
    }

    private fun step(draft: Double = DRAFT): Body = endRounded(topped(Booleans.union(boss(draft), side()).orThrow()))

    @Test
    fun theRimsRoundRunsDownTheStepToWhereTheFacetCutsIt() {
        val step = step()
        assertEquals(emptyList(), BodyCheck.findings(step), "a sound step")
        RADII.forEach { assertRounds(step, it) }
    }

    /**
     * At the side boss's far end the round's contact on the top crosses the end's edge with the top past where the edge
     * ends at the wall: the edge runs on to it, along the meeting of its faces, though its curve as filed stops short.
     */
    @Test
    fun theEndsEdgeRunsOnPastWhereItsFiledCurveStops() {
        val step = filedEnd(step())
        assertEquals(emptyList(), BodyCheck.findings(step), "a sound step")
        RADII.forEach { assertRounds(step, it) }
    }

    /** The same on a boss with no draft: its wall a cylinder, under the step only a few tenths high. */
    @Test
    fun theRimsRoundRunsDownTheStepOnAStraightWall() {
        val step = step(0.0)
        assertEquals(emptyList(), BodyCheck.findings(step), "a sound step")
        RADII.forEach { assertRounds(step, it, 0.0) }
    }
}
