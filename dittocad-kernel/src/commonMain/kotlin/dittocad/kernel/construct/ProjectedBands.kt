package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.hypot

internal class ProjectedBands(
    private val body: Body,
    private val face: Face,
    asked: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    private val fit = asked.over(body)
    private val steps = NormalSteps(body, face, fit, neighbours = neighbours)

    fun moved(distance: Double): Body? {
        val uses = face.loops.singleOrNull()?.coedges ?: return null
        if (!distance.isFinite() || abs(distance) <= fit.linear || !band(uses)) return null
        val advance = if (face.forward) distance else -distance
        return steps.offset(advance)?.let { landing ->
            if (uses.any { it.edge.curve is ContactCurve }) {
                restore(uses, distance, landing)
            } else {
                raise(uses, advance, landing)
            }
        }
    }

    private fun band(uses: List<Coedge>): Boolean {
        val simple = uses.size == face.edges.size && uses.map { it.startVertex }.distinct().size == uses.size
        if (face.surface is Cylinder) return simple && cylindrical(uses)
        val turn = face.surface is Cone || face.surface is Torus
        val rims = uses.count { it.edge.curve is Circle }
        return turn && simple && rims == 2 && uses.size > rims && uses.all {
            val curve = it.edge.curve
            curve is Circle || curve is BSplineCurve || curve is Ellipse || curve is ContactCurve
        }
    }

    private fun touches(edge: Edge, owner: Face, source: Face): Boolean {
        val beside = neighbours(edge).singleOrNull { it !== owner } ?: return false
        return source.surface is Cylinder || smoothAlong(edge, source, beside, fit)
    }

    private fun raise(uses: List<Coedge>, advance: Double, landing: Surface): Body? {
        val cone = face.surface as? Cone
        val loose = face.strays.values.any { it + fit.linear >= abs(advance) }
        if (loose || (cone != null && !clearOfAxis(uses, cone, advance))) return null
        val walls = uses.associate { use ->
            val owner = neighbours(use.edge).singleOrNull { it !== face } ?: return null
            use.edge to owner
        }
        return if (face.surface is Cylinder || walls.all { (edge, wall) -> smoothAlong(edge, face, wall, fit) }) {
            val rim = Rim(uses, walls)
            joined(rim, advance, landing)
        } else {
            null
        }
    }

    // The projected radius varies linearly with height on a cone, including between trim vertices.
    private fun clearOfAxis(uses: List<Coedge>, cone: Cone, advance: Double): Boolean {
        val axis = cone.frame.z
        val rise = advance / hypot(1.0, cone.slope)
        return uses.all { use ->
            val edge = use.edge
            val stops = edge.curve.extremes(axis, edge.start, edge.end) + edge.start + edge.end
            stops.all { t ->
                val height = (edge.curve.point(t) - cone.frame.origin) dot axis
                cone.radius + height * cone.slope + rise > fit.linear
            }
        }
    }

    // Two spline ends can agree with each other more closely than with their shared imported vertex.
    private inner class Rim(uses: List<Coedge>, walls: Map<Edge, Face>) {
        private val aligned = uses.mapIndexedNotNull { i, next ->
            val previous = uses[(i + uses.lastIndex) % uses.size]
            val v = next.startVertex
            val p = next.edge.curve.point(next.startParameter)
            val q = previous.edge.curve.point(previous.endParameter)
            val pair = previous.edge.curve is BSplineCurve && next.edge.curve is BSplineCurve
            val simple = pair && walls[previous.edge] === walls[next.edge]
            val snapped = p.distanceTo(v.position) > fit.linear && p.distanceTo(q) <= fit.linear
            if (simple && snapped && incidentEdgeCount(v) == 2) {
                v to Vertex(p)
            } else {
                null
            }
        }.toMap()

        private fun incidentEdgeCount(v: Vertex): Int = body.facesAt[v].orEmpty()
            .flatMapTo(LinkedHashSet()) { it.edges }
            .count { it.startVertex === v || it.endVertex === v }

        private val changes = walls.keys.mapNotNull { e ->
            val a = aligned[e.startVertex]
            val b = aligned[e.endVertex]
            if (a == null && b == null) null else e to Edge(e.curve, e.start, e.end, a ?: e.startVertex, b ?: e.endVertex)
        }.toMap()

        private fun put(use: Coedge) = changes[use.edge]?.let { Coedge(it, use.forward) } ?: use

        val run = uses.map(::put)
        val affected = changes.keys.map(walls::getValue).distinct().associateWith { wall ->
            listOf(wall.withLoops(wall.loops.map { loop -> Loop(loop.coedges.map(::put)) }))
        }
    }

    private fun rail(v: Vertex, landing: Surface): Edge {
        val p = v.position
        val delta = landing.point(landing.parameters(p)) - p
        return Edge(Line(p, delta.normalized()), 0.0, delta.length, v, Vertex(p + delta))
    }

    private fun joined(rim: Rim, advance: Double, landing: Surface): Body? {
        val rails = rim.run.associate { it.startVertex to rail(it.startVertex, landing) }
        val sides = rim.run.mapIndexed { i, use ->
            val side = strip(use, rails, advance, landing) ?: return null
            val panel = side.panel(FaceName("${face.name.value}~step$i"), rails)
            side.top to panel
        }
        if (sides.any { body.facesCalled(it.second.name).isNotEmpty() }) return null
        val cap = Face(landing, face.forward, listOf(Loop(sides.map { it.first })), face.name, face.origins)
        val made = carriedBody(body, rim.affected + (face to listOf(cap)), sides.map { it.second })
        return made.takeIf { good(it) }
    }

    private fun good(made: Body): Boolean = BodyCheck.soundSince(made, listOf(body), fit)

    private fun strip(use: Coedge, rails: Map<Vertex, Edge>, advance: Double, landing: Surface): NormalSteps.Strip? {
        val edge = use.edge
        if (edge.curve is Line || (edge.curve is Circle && face.surface !is Cylinder)) return steps.strip(use, rails, advance, null)
        val a = rails.getValue(edge.startVertex).endVertex
        val b = rails.getValue(edge.endVertex).endVertex
        val projection = ContactCurve(edge.curve, landing)
        val top = Edge(projection, edge.start, edge.end, a, b)
        val panel = Ruled(edge.curve, projection, edge.start..edge.end)
        return NormalSteps.Strip(use, Coedge(top, use.forward), panel, use.forward)
    }

    private fun restore(uses: List<Coedge>, distance: Double, landing: Surface): Body? {
        val sides = uses.map { base(it, distance) ?: return null }
        val walls = sides.map { it.first }.toSet()
        val rim = sides.map { it.second }
        if (walls.size != uses.size || rim.indices.any { rim[it].endVertex !== rim[(it + 1) % rim.size].startVertex }) return null
        val cap = Face(landing, face.forward, listOf(Loop(rim)), face.name, face.origins)
        val changes = walls.associateWith { emptyList<Face>() } + (face to listOf(cap))
        return if (sides.all { (wall, base) -> touches(base.edge, wall, cap) }) {
            carriedBody(body, changes, emptyList()).takeIf { good(it) }
        } else {
            null
        }
    }

    private fun base(use: Coedge, distance: Double): Pair<Face, Coedge>? {
        val wall = neighbours(use.edge).singleOrNull { it !== face } ?: return null
        val path = wall.loops.singleOrNull()?.coedges?.takeIf { it.size == 4 } ?: return null
        val i = path.indexOfFirst { it.edge === use.edge }
        val from = path[(i + 1) % path.size]
        val base = path[(i + 2) % path.size]
        val to = path[(i + 3) % path.size].reversed()
        val reaches = follows(from, distance) && follows(to, distance)
        return (wall to base).takeIf { reaches && parallel(use.edge, base.edge, wall.surface) }
    }

    private fun follows(rail: Coedge, distance: Double): Boolean {
        val p = rail.startVertex.position
        val q = rail.endVertex.position
        val projected = face.surface.point(face.surface.parameters(q))
        val deviation = face.surface.signedDistance(q) * (if (face.forward) 1.0 else -1.0) - distance
        return rail.edge.curve is Line && projected.distanceTo(p) <= fit.linear && abs(deviation) <= fit.linear
    }

    private fun parallel(front: Edge, back: Edge, panel: Surface): Boolean {
        val trace = front.curve
        return when {
            trace is Circle -> back.curve is Circle
            trace is Line -> back.curve is Line
            trace is ContactCurve && panel is Ruled -> trace.spine === back.curve && trace.surface === face.surface
            else -> false
        }
    }
}

private fun cylindrical(uses: List<Coedge>): Boolean {
    val curves = uses.map { it.edge.curve }
    val trimmed = curves.any { it is Ellipse || it is BSplineCurve || it is ContactCurve }
    return trimmed && curves.all {
        when (it) {
            is BSplineCurve, is Line, is Circle, is Ellipse, is ContactCurve -> true
            else -> false
        }
    }
}
