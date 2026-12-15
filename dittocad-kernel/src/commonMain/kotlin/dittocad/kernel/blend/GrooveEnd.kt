package dittocad.kernel.blend

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Vertex

internal fun Body.cutToRim(
    chain: List<Wedge>,
    pieces: List<VaryingSection>,
    ends: Pair<Double, Double>?,
    tolerance: Tolerance,
    cut: (Pair<Double, Double>?) -> Body,
): Body {
    if (ends == null) return cut(null)
    val first = if (chain.size == 1) chain.first().edge.startVertex else freeEnd(chain.first(), chain[1])
    val last = if (chain.size == 1) chain.last().edge.endVertex else freeEnd(chain.last(), chain[chain.lastIndex - 1])
    val from = pieces.first().atRim(this, first, tolerance) ?: ends.first
    val until = pieces.last().atRim(this, last, tolerance) ?: ends.second
    val rim = from to until
    return if (rim == ends) cut(ends) else outcomeOf { cut(rim) }.orNull() ?: cut(ends)
}

private fun VaryingSection.atRim(body: Body, end: Vertex, tolerance: Tolerance): Double? {
    val spine = path as? IntersectionCurve ?: return null
    val wall = listOf(first, second).singleOrNull { it.surface is Cylinder } ?: return null
    val centre = spine.above(end.position, tolerance) ?: return null
    val t = spine.parameter(centre)
    val contact = if (first === wall) onFirst else onSecond
    val point = contact.point(t)
    return t.takeIf {
        radius != null && (spine.point(t) - centre).length <= tolerance.linear && body.edgesEnding(end).any { rim ->
            rim.curve is Line && wall in body.facesOn(rim) && (rim.curve.point(rim.parameterOf(point)) - point).length <= tolerance.linear
        }
    }
}

// The cylinder contact reaches its straight boundary when the centre reaches the same generator on the offset.
private fun IntersectionCurve.above(vertex: Vec3, tolerance: Tolerance): Vec3? {
    val offsets = listOf(first, second)
    val cone = offsets.filterIsInstance<Cone>().singleOrNull()
    val cylinder = offsets.filterIsInstance<Cylinder>().singleOrNull()
    if (cone == null || cylinder == null) return null
    val axis = cone.frame.z
    if ((axis cross cylinder.frame.z).length > tolerance.angular || cone.slope == 0.0) return null
    val radial = vertex - cylinder.frame.origin
    val base = cylinder.frame.origin + (radial - axis * (radial dot axis)).normalized() * cylinder.radius
    val off = base - cone.frame.origin
    val ring = (off - axis * (off dot axis)).length
    return base + axis * ((ring - cone.radius) / cone.slope - (off dot axis))
}
