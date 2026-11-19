package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.transformed
import kotlin.math.abs
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.fail

/**
 * A part seated on another's face, its own face turned a few hundredths of a degree from it, so that the two cross
 * halfway across (a cowling on a carriage, each drawn at its own thirty degrees). The seated part's edge crosses the
 * face it sits on as shallowly, and a few hundredths of a nanometre off its own face moves where it crosses tens of
 * nanometres along it: the curve where the two faces meet stops there all the same.
 */
class ShallowEdgeCrossingTest {
    @Test
    fun aPartSeatedAHairAskewIsIntersected() {
        val base = box(LONG, DEEP, HIGH, Vec3(0.0, 0.0, -HIGH), "base")
        val seated = box(LONG - 2 * INSET, DEEP, HIGH, Vec3(INSET, 0.0, 0.0), "seated")
            .transformed(Transform.rotation(Vec3.X, TILT, Vec3(0.0, DEEP / 2, 0.0)))
            .let(::edgeNudged)
        val shared = (LONG - 2 * INSET) * (DEEP / 2) * (DEEP / 2) * tan(TILT) / 2
        listOf(base to seated, seated to base).forEach { (target, other) ->
            when (val met = Booleans.intersect(target, other)) {
                is Outcome.Done -> assertNear(shared, MassProperties.of(met.value).volume, 1e-7, "the sliver the two share")
                is Outcome.Failed -> fail("refused: ${met.failure}")
            }
        }
    }

    /** [body] with the bottom edge at its near end written [NUDGE] above its bottom face: within the tolerance, as a file's may be. */
    private fun edgeNudged(body: Body): Body {
        val heel = body.edges.single { edge -> edge.midpoint.let { abs(it.x - INSET) < 1e-9 && abs(it.z) < 1e-3 } }
        val line = heel.curve as Line
        val moved = Edge(Line(line.origin + Vec3(0.0, 0.0, NUDGE), line.direction), heel.start, heel.end, heel.startVertex, heel.endVertex)
        val retraced = { loop: Loop -> Loop(loop.coedges.map { use -> if (use.edge === heel) Coedge(moved, use.forward) else use }) }
        return Body(body.faces.map { Face(it.surface, it.forward, it.loops.map(retraced), it.name, it.origins) })
    }

    private companion object {
        const val LONG = 10.0
        const val DEEP = 4.0
        const val HIGH = 3.0
        const val INSET = 2.0
        const val TILT = 0.0005
        const val NUDGE = 3e-8
    }
}
