package dittocad.kernel.blend

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.sqrt

// Carry the upright's section along the ellipse shared by the two fillets.
internal class EvenFillet(private val edge: Edge, private val foot: Circle, private val rise: Vec3, outward: Double) {
    private val centre = foot.frame.origin
    private val a = foot.point(edge.start) - centre
    private val b = foot.point(edge.end) - centre
    private val cosine = (a dot b) / (foot.radius * foot.radius)
    private val bisector = (a + b) / (1.0 + cosine)
    private val run = bisector * (outward * rise.length / foot.radius)

    val top = foot.copy(frame = foot.frame.copy(origin = centre + rise + run))

    // In each direction the middle control is the meeting of the end tangents of the arc.
    val surface: BSplineSurface by lazy {
        val offsets = listOf(Vec3.ZERO, rise, run + rise)
        val rows = listOf(a, bisector, b).map { radial -> offsets.map { centre + radial + it } }
        val weights = listOf(1.0, sqrt((1.0 + cosine) / 2.0), 1.0).map { listOf(it, it / sqrt(2.0), it) }
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        BSplineSurface(2, 2, knots, knots, rows, weights)
    }

    fun rail(low: Vertex, high: Vertex): Edge {
        val frame = Frame(low.position + run, -run.normalized(), rise.normalized())
        val ellipse = Ellipse(frame, run.length, rise.length)
        return along(ellipse, low, high, low.position + rise)
    }
}
