package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

internal class ShaftFlats(private val wall: Double, private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    fun inset(shoulder: Face, loop: Loop, path: ProfileLoop.Path): ProfileLoop? {
        val uses = loop.coedges
        if (uses.size != path.segments.size || path.isCounterclockwise) return null
        val out = shoulder.normalAtMiddleOf(uses.first().edge)
        val sides = uses.map { use ->
            incident(use.edge).singleOrNull { it !== shoulder }?.takeIf { supports(it, use.edge, out) } ?: return null
        }
        val rails = sides.indices.filterNot { small(sides[it]) }
        val pieces = path.pieces
        return if (rails.isEmpty() || !rounded(sides, loop)) null else section(rails.map { pieces[it] })
    }

    private fun supports(side: Face, edge: Edge, out: Vec3): Boolean = when (val surface = side.surface) {
        is Plane -> edge.curve is Line && abs(surface.frame.z dot out) <= fit.angular
        is Cylinder ->
            side.forward && edge.curve is Circle && edge.end - edge.start < PI && (surface.frame.z cross out).length <= fit.angular
        else -> false
    }

    private fun small(face: Face) = (face.surface as? Cylinder)?.let { it.radius <= wall } == true

    private fun rounded(sides: List<Face>, loop: Loop) = sides.indices.all { i ->
        val j = (i + 1) % sides.size
        val a = sides[i]
        val b = sides[j]
        val p = loop.coedges[i].endVertex.position
        small(a) != small(b) && (a.normalAt(p) - b.normalAt(p)).length <= fit.angular
    }

    private class Flat(val from: Vec2, val to: Vec2)

    private fun section(pieces: List<Pair<Vec2, Segment>>): ProfileLoop? {
        val first = pieces.firstNotNullOfOrNull { it.second as? Segment.ArcTo } ?: return null
        val centre = first.centre
        val radius = first.end.distanceTo(centre) - wall
        val segments = pieces.map { it.second }
        if (radius <= fit.linear || !alternates(segments, centre, radius)) return null
        return clipped(pieces, centre, radius)
    }

    private fun clipped(pieces: List<Pair<Vec2, Segment>>, centre: Vec2, radius: Double): ProfileLoop? {
        val flats = pieces.mapNotNull { (start, segment) ->
            if (segment is Segment.LineTo) chord(start, segment.end, centre, radius) ?: return null else null
        }
        val loop = flats.zip(flats.drop(1) + flats.first()).flatMap { (here, next) ->
            if (((here.to - centre) cross (next.from - centre)) >= -radius * fit.linear) return null
            listOf(Segment.LineTo(here.to), Segment.ArcTo(next.from, centre, false))
        }
        return ProfileLoop.Path(flats.first().from, loop)
    }

    private fun alternates(segments: List<Segment>, centre: Vec2, radius: Double) = segments.indices.all { i ->
        val side = segments[i]
        val next = segments[(i + 1) % segments.size]
        when (side) {
            is Segment.ArcTo ->
                next is Segment.LineTo && !side.counterclockwise &&
                    side.centre.distanceTo(centre) <= fit.linear && abs(side.end.distanceTo(centre) - wall - radius) <= fit.linear
            is Segment.LineTo -> next is Segment.ArcTo
            is Segment.CurveTo -> false
        }
    }

    private fun chord(a: Vec2, b: Vec2, centre: Vec2, radius: Double): Flat? {
        val along = (b - a) * (1.0 / b.distanceTo(a))
        val out = Vec2(-along.y, along.x)
        val h = ((a - centre) dot out) - wall
        if (h <= fit.linear || h >= radius - fit.linear) return null
        val reach = sqrt(radius * radius - h * h)
        val middle = centre + out * h
        return Flat(middle - along * reach, middle + along * reach)
    }
}
