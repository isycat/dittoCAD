package dittocad.kernel.blend

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.tan

/**
 * How far past [edge]'s ends its fillet runs to meet a fillet of another radius on an edge that shares a face and an
 * end with it: the two touch where their contacts on that face cross, each contact lying off its edge by its radius
 * times the tangent of half the angle its faces turn by, so that far divided by the sine of the angle between the
 * edges, and the ball's own radius beyond. Nothing where no such fillet meets it. [radius] is an edge's fillet radius,
 * null where it has none; [faces] are the two faces an edge lies between.
 */
internal fun Body.pastCorners(edge: Edge, tolerance: Tolerance, faces: (Edge) -> List<Face>, radius: (Edge) -> Double?): Double {
    val own = radius(edge) ?: return 0.0
    return listOf(edge.startVertex, edge.endVertex).maxOf { vertex ->
        edgesAt[vertex].orEmpty().filter { it !== edge }.maxOfOrNull { other ->
            val size = radius(other)?.takeIf { abs(it - own) > tolerance.linear }
            val shares = faces(other).any { face -> faces(edge).any { it === face } }
            if (size == null || !shares) return@maxOfOrNull 0.0
            pastCorner(vertex, Sized(edge, own, faces(edge)), Sized(other, size, faces(other)), tolerance)
        } ?: 0.0
    }
}

/** An edge with its fillet's radius and the faces it lies between. */
private class Sized(val edge: Edge, val radius: Double, val faces: List<Face>)

private fun pastCorner(vertex: Vertex, own: Sized, other: Sized, tolerance: Tolerance): Double {
    val at = vertex.position
    val way = { of: Edge -> of.curve.derivative(of.parameterOf(at)).normalized() }
    val off = { of: Sized ->
        val (one, another) = of.faces.map { it.normalAt(at) }
        of.radius * tan(acos((one dot another).coerceIn(-1.0, 1.0)) / 2)
    }
    val sine = (way(own.edge) cross way(other.edge)).length
    return if (sine <= tolerance.angular) 0.0 else (off(own) + off(other)) / sine + own.radius
}
