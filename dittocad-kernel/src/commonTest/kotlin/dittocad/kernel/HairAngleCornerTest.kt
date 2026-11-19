package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.fail

/**
 * Two copies of a part, one shorter, whose top face ends in a corner a hair's angle wide, as a file writes it: its two
 * edges there each a fraction of a micron off where they belong, the one running on across the other's side before the
 * corner (two cowlings of one design, intersected). Both edges are split where it does, and their pieces up to the corner
 * are one edge: the top face holds nothing between them.
 */
class HairAngleCornerTest {
    @Test
    fun copiesOfAPartWithAHairAngleCornerAreIntersected() {
        val long = loosened(knife(LONG, "long"))
        val short = loosened(knife(SHORT, "short"))
        val shared = SHORT * SHORT * SLOPE / 2 * HIGH
        listOf(long to short, short to long).forEach { (target, other) ->
            when (val met = Booleans.intersect(target, other)) {
                is Outcome.Done -> assertNear(shared, MassProperties.of(met.value).volume, 1e-6, "the shorter copy")
                is Outcome.Failed -> fail("refused: ${met.failure}")
            }
        }
    }

    /** A knife's blade [length] long, its point at the origin, between y = 0 and a side rising [SLOPE] across it. */
    private fun knife(length: Double, name: String): Body =
        Solids.extrude(Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(length, 0.0), Vec2(length, length * SLOPE))), Frame.WORLD, HIGH, name)
            .orThrow()

    /**
     * [body] with the top's edge along the sloping side written [ACROSS] over towards y = 0 and half [ABOVE] up, so it
     * crosses that side's plane four microns short of the point, and the top's edge along y = 0 [ABOVE] over the top, loose
     * as a file's may be: the crossing lies within as far of it as it strays and splits it too.
     */
    private fun loosened(body: Body): Body {
        val top = { edge: Edge -> abs(edge.midpoint.z - HIGH) < 1e-9 && edge.curve is Line }
        val slope = body.edges.single { top(it) && it.midpoint.y > 1e-9 && abs(it.midpoint.y - it.midpoint.x * SLOPE) < 1e-9 }
        val flat = body.edges.single { top(it) && abs(it.midpoint.y) < 1e-9 }
        val across = Vec3(SLOPE, -1.0, 0.0) * (ACROSS / hypot(SLOPE, 1.0))
        val moved = mapOf(slope to across + Vec3(0.0, 0.0, ABOVE / 2), flat to Vec3(0.0, 0.0, ABOVE)).mapValues { (edge, off) ->
            val line = edge.curve as Line
            Edge(Line(line.origin + off, line.direction), edge.start, edge.end, edge.startVertex, edge.endVertex)
        }
        val retraced = { loop: Loop -> Loop(loop.coedges.map { use -> moved[use.edge]?.let { Coedge(it, use.forward) } ?: use }) }
        return Body(body.faces.map { Face(it.surface, it.forward, it.loops.map(retraced), it.name, it.origins) })
    }

    private companion object {
        const val LONG = 10.0
        const val SHORT = 8.0
        const val HIGH = 3.0
        const val SLOPE = 1e-5
        const val ACROSS = 4e-8
        const val ABOVE = 1.5e-7
    }
}
