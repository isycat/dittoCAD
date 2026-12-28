package dittocad.kernel.construct

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.Sweep
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.locate
import kotlin.math.abs
import kotlin.math.sqrt

// Cut exactly until the flat strip disappears. Beyond it the two rounds share one moving contact.
internal fun Body.rolledOn(
    rounds: List<Round>,
    radius: Double,
    tolerance: Tolerance,
    atLimit: (Double) -> Body,
): Body? {
    if (rounds.isEmpty() || rounds.any { !it.arc.convex || it.radius >= radius }) return null
    val plans = rounds.map { round ->
        round.face to (contactFor(round, radius, tolerance) ?: return null)
    }.toMap()
    val limit = plans.values.minOf { it.limit }
    if (plans.values.any { it.limit - limit > Tolerance.DEFAULT.linear }) return null
    val base = atLimit(limit)
    val steps = plans.map { (name, plan) -> plan.on(base, name) ?: return null }
    val move = RollingContact(steps, radius - limit)
    val corners = steps.flatMap { it.face.edges }.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()
    val local = corners.flatMap { base.facesAt.getValue(it) }.distinct()
    RoundWork.contactFaces += local.size
    val changed = Resurfacing(Body(local), move, tolerance).remadeFaces()
    val result = carriedBody(base, changed, emptyList())
    return result.takeIf { BodyCheck.soundSince(it, listOf(base), tolerance) }
}

private fun Body.contactFor(round: Round, radius: Double, tolerance: Tolerance): StripContact? {
    val (a, b) = round.pairs().singleOrNull() ?: return null
    val edge = Blends.edgesBetween(this, a, b).singleOrNull() ?: return null
    val uses = usesOf[edge] ?: return null
    if (edge.curve !is Line || uses.any { it.first.surface !is Plane }) return null
    val first = uses.singleOrNull { it.second.forward }?.first ?: return null
    val second = uses.singleOrNull { !it.second.forward }?.first ?: return null
    val sweep = Sweep(edge, first, second, Section.Round(radius), tolerance)
    if (!sweep.convex) return null
    return listOf(first, second).mapNotNull { wall -> pastStrip(sweep, wall, radius) }.singleOrNull()
}

private fun Body.pastStrip(sweep: Sweep, wall: Face, radius: Double): StripContact? {
    val along = sweep.direction
    val from = sweep.edge.startVertex.position
    val to = sweep.edge.endVertex.position
    val on = sweep.contact(wall).origin
    val strip = Aabb.of(listOf(from, to, on, on + (to - from)))
    val fit = Tolerance.DEFAULT
    return wall.edgeTree.overlapping(strip, fit.linear).mapNotNull { index ->
        val edge = wall.edges[index]
        val line = edge.curve as? Line ?: return@mapNotNull null
        if (edge === sweep.edge || (line.direction cross along).length > fit.angular) return@mapNotNull null
        val width = (edge.midpoint - from) dot sweep.into(wall)
        if (width <= fit.linear || width >= sweep.setback - fit.linear) return@mapNotNull null
        val (side, round) = hollowAlong(edge, wall, along) ?: return@mapNotNull null
        val ends = listOf(edge.startVertex, edge.endVertex).map { (it.position - from) dot along }
        val low = maxOf(0.0, ends.min())
        val high = minOf((to - from) dot along, ends.max())
        if (high - low <= fit.linear) return@mapNotNull null
        val shift = along * ((high + low) / 2.0)
        if (wall.locate(on + shift, fit) != Containment.OUTSIDE) return@mapNotNull null
        val other = if (wall === sweep.forward) sweep.backward else sweep.forward
        val limit = radius * width / sweep.setback
        val result = sweep.tangent(other, side, round, limit) ?: return@mapNotNull null
        result.takeIf { side.locate(it.cove.second + shift, fit) != Containment.OUTSIDE }
    }.singleOrNull()
}

private fun Body.hollowAlong(edge: Edge, wall: Face, along: Vec3): Pair<Face, Cylinder>? {
    val side = facesOn(edge).singleOrNull { it !== wall } ?: return null
    val round = side.surface as? Cylinder ?: return null
    val angular = Tolerance.DEFAULT.angular
    if (side.forward || (round.frame.z cross along).length > angular) return null
    return (side to round).takeIf { wall.normalAt(edge.midpoint).distanceTo(side.normalAt(edge.midpoint)) <= angular }
}

// The centre runs along the offset plane until it lies one sum of radii from the other axis.
private fun Sweep.tangent(other: Face, side: Face, round: Cylinder, limit: Double): StripContact? {
    val was = axis?.origin ?: return null
    val along = into(other)
    val at = round.frame.origin + direction * ((was - round.frame.origin) dot direction)
    val radius = section.size
    val reach = radius + round.radius
    val gap = was - at
    val run = gap dot along
    val normal = gap - along * run
    val square = reach * reach - (normal dot normal)
    if (square <= 0.0 || run <= 0.0) return null
    val step = along * (sqrt(square) - run)
    val moved = was + step
    val touch = at + (moved - at) * (round.radius / reach)
    return StripContact(limit, moved, radius, side.name to touch, other.name to (contact(other).origin + step))
}

private class StripContact(
    val limit: Double,
    val centre: Vec3,
    val radius: Double,
    val cove: Pair<FaceName, Vec3>,
    val wall: Pair<FaceName, Vec3>,
) {
    fun on(body: Body, name: FaceName): RollingStep? {
        val face = body.faceNamed(name) ?: return null
        val original = face.surface as? Cylinder ?: return null
        val frame = original.frame
        val target = Cylinder(Frame(centre, frame.x, frame.y), radius)
        val rails = listOf(cove, wall).associate { (support, point) ->
            val edge = face.edges.singleOrNull { e -> e.curve is Line && body.facesOn(e).any { it.name == support } } ?: return null
            edge to Line(point, (edge.curve as Line).direction)
        }
        val ends = rails.flatMap { (edge, rail) ->
            listOf(edge.startVertex, edge.endVertex).mapNotNull { end ->
                val cap = body.facesAt.getValue(end).singleOrNull { edge !in it.edges } ?: return@mapNotNull null
                val at = rail.parameter(end.position)
                val reach = cap.bounds.size.length
                val roots = curveSurfaceContact(rail, at - reach, at + reach, cap.surface, Tolerance.DEFAULT)
                val t = roots.parameters.minByOrNull { abs(it - at) } ?: return null
                end to rail.point(t)
            }
        }.toMap()
        return RollingStep(face, target, rails, ends)
    }
}

private class RollingStep(val face: Face, val target: Cylinder, val rails: Map<Edge, Line>, val ends: Map<Vertex, Vec3>)

private class RollingContact(steps: List<RollingStep>, private val change: Double) : SurfaceMove {
    private val targets = steps.associate { it.face to it.target }
    private val rails = steps.flatMap { it.rails.toList() }.toMap()
    override val railEnds = steps.flatMap { it.ends.toList() }.toMap()

    override fun distanceOf(face: Face) = if (face in targets) change else 0.0

    override fun surfaceOf(face: Face) = targets[face] ?: face.surface

    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3) = rails[edge]

    override fun curveGone(edge: Edge, a: Face, b: Face) = rails[edge]?.let(::Gone)

    override fun curveCarried(edge: Edge, a: Face, b: Face) = rails[edge]
}
