package dittocad.kernel

import dittocad.kernel.construct.OffsetMove
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.construct.SurfaceMove
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertTrue

/** An edge a move makes is a piece of its curve from a lower parameter to a higher one (regression case 397). */
class EdgeSpanTest {
    private val top = FaceName("box.top")

    /**
     * A move that carries an edge on a curve running against it leaves the edge on that curve from its end to its
     * start: every edge of the body made runs up its curve, and the body is the block that much taller.
     */
    @Test
    fun anEdgeCarriedOnACurveThatRunsAgainstItRunsFromItsEndToItsStart() {
        val lift = OffsetMove({ if (it.name == top) LIFT else 0.0 }, Tolerance.DEFAULT)
        val against = object : SurfaceMove by lift {
            override fun curveCarried(edge: Edge, a: Face, b: Face): Curve? =
                (edge.curve as? Line)?.takeIf { top in listOf(a.name, b.name) }?.let { Line(it.origin + Vec3.Z * LIFT, -it.direction) }
        }
        val moved = Resurfacing(box(SIDE, SIDE, SIDE), against, Tolerance.DEFAULT).result()
        assertTrue(moved.edges.all { it.start < it.end }, "every edge runs up its curve")
        assertNear(SIDE * SIDE * (SIDE + LIFT), checkedProperties(moved).volume)
    }

    private companion object {
        const val SIDE = 10.0
        const val LIFT = 2.0
    }
}
