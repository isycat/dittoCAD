package dittocad.kernel.blend

import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/** A face of one blend, the face of the next it runs on into without a crease, and the [edge] between them. */
internal class SidePass(val from: Face, val onto: Face, val edge: Edge)

/**
 * Two chamfers of one size whose edges run on into each other smoothly at a vertex, where each of the first's faces
 * runs on into one of the second's: [sides], the two edges between those faces. Either cut may reach its side's edge
 * before its own edge reaches the vertex, or only past it. Between the first place either changes face, or the vertex,
 * and the last, the chamfer is a band of its own for each pair of faces it lies between, along whichever of the two
 * edges runs there; where both change at the vertex, the two chamfers end on one line across it.
 */
internal class ChamferPass(
    private val vertex: Vertex,
    private val a: Ending,
    private val b: Ending,
    private val sides: List<SidePass>,
    private val tolerance: Tolerance,
    private val near: Double,
) {
    private val at = vertex.position
    private val meeting = tolerance.copy(linear = near)

    /** A place on the way from the first edge through the vertex onto the second: at [t] of [along]'s edge, [off] the vertex. */
    private class Place(val along: Ending, val t: Double, val off: Double)

    /** Where a side's cut changes face: the [place] and the point on the side's edge. */
    private class Change(val place: Place, val point: Vec3)

    /** The chamfer between two places: its [surface], the edge it runs along, and the faces its two cuts lie on. */
    private class Band(val along: Ending, val from: Place, val to: Place, val faces: List<Face>, val surface: Ruled)

    /** The two chamfers' ends on each other, the faces between them named by [cornerName]. */
    fun joint(cornerName: (List<Face>) -> FaceName): Joint? {
        val changes = sides.map { changeOn(it) ?: return null }
        val places = (changes.map { it.place } + Place(a, corner(a), 0.0)).sortedBy { it.off }.distinctBy { it.off }
        val bands = places.zipWithNext { from, to -> band(from, to, changes) }
        val points = places.map { place -> sides.indices.map { side -> pointAt(place, side, changes[side], bands) } }
        val corners = points.map { it.map(::Vertex) }
        val sections = corners.map { (p, q) -> segment(p, q) }
        val loose = LinkedHashMap<Vertex, Double>()
        val meets = { cut: Curve, end: Vertex ->
            val miss = cut.point(cut.parameter(end.position)).distanceTo(end.position)
            if (miss > tolerance.linear) loose[end] = maxOf(miss, loose[end] ?: 0.0)
            miss <= near
        }
        val joined = sides.indices.all {
            meets(a.contactOn(sides[it].from), corners.first()[it]) &&
                meets(b.contactOn(sides[it].onto), corners.last()[it])
        }
        if (!joined) return null
        val cuts = bands.mapIndexed { i, band ->
            listOf(band.surface.first, band.surface.second).mapIndexed { side, cut ->
                val (from, to) = corners[i][side] to corners[i + 1][side]
                val (s, e) = timeOf(band, band.from) to timeOf(band, band.to)
                val ends = listOf(cut.point(s) to from, cut.point(e) to to)
                ends.forEach { (point, end) ->
                    val miss = point.distanceTo(end.position)
                    if (miss > near) return null
                    if (miss > tolerance.linear) loose[end] = maxOf(miss, loose[end] ?: 0.0)
                }
                if (s < e) Edge(cut, s, e, from, to) else Edge(cut, e, s, to, from)
            }
        }
        val faces = bands.mapIndexed { i, band ->
            val span = listOf(timeOf(band, band.from), timeOf(band, band.to))
            val forward = facesOut(band.surface, band.along, span.min()..span.max(), at)
            val loop = closedLoop(listOf(cuts[i][0], sections[i + 1], cuts[i][1], sections[i]), band.surface, forward)
            Face(band.surface, forward, listOf(loop), cornerName((band.faces + band.along.first + band.along.second).distinct()))
        }
        return Joint(
            ends = sides.indices.associate { side ->
                sides[side].edge to corners[places.indexOfFirst { it.off == changes[side].place.off }][side]
            },
            contacts = sides.indices.flatMap { side ->
                listOf((a.edge to sides[side].from) to corners.first()[side], (b.edge to sides[side].onto) to corners.last()[side])
            }.toMap(),
            links = bands.indices.flatMap { i -> bands[i].faces.zip(cuts[i]) }.groupBy({ it.first }, { it.second }),
            blendEnds = mapOf(a.edge to listOf(sections.first()), b.edge to listOf(sections.last())),
            corners = faces,
            loose = loose,
            looseEdges = sections.associateWith { cut -> maxOf(loose[cut.startVertex] ?: 0.0, loose[cut.endVertex] ?: 0.0) }
                .filterValues { it > 0.0 },
        )
    }

    private fun corner(ending: Ending) = ending.edge.parameterOf(at)

    /** How the parameter of [ending]'s edge runs into it from the vertex. */
    private fun inward(ending: Ending) = if (corner(ending) - ending.edge.start <= ending.edge.end - corner(ending)) 1.0 else -1.0

    /** Where the chamfer's cut comes to [side]'s edge: short of the vertex on the first edge, past it on the second, or at it. */
    private fun changeOn(side: SidePass): Change? {
        val (before, after) = crossing(a, side.from, side.edge) to crossing(b, side.onto, side.edge)
        return listOfNotNull(before, after).firstOrNull { it.place.off == 0.0 }
            ?: before?.takeIf { it.place.off < 0.0 } ?: after?.takeIf { it.place.off > 0.0 }
    }

    private fun crossing(ending: Ending, face: Face, edge: Edge): Change? {
        val point = tried { crossingNear(ending.contactOn(face), edge.curve, at, meeting) } ?: return null
        val curve = ending.edge.curve
        val from = corner(ending)
        val raw = curve.parameter(point)
        val t = curve.period?.let { from + wrapped(raw - from, -it / 2, it) } ?: raw
        val into = (t - from) * inward(ending) * if (ending === a) -1.0 else 1.0
        val reach = abs(t - from) * curve.derivative(from).length
        return Change(Place(ending, t, if (reach <= near) 0.0 else into), point)
    }

    private fun band(from: Place, to: Place, changes: List<Change>): Band {
        val along = if (to.off <= 0.0) a else b
        val span = listOf(from, to).map { if (it.off == 0.0) corner(along) else it.t }.let { (s, e) -> minOf(s, e)..maxOf(s, e) }
        val faces = sides.indices.map { if (changes[it].place.off <= from.off) sides[it].onto else sides[it].from }
        val (first, second) = faces.mapIndexed { side, face ->
            val beside = (if (face === sides[side].from) a else b).contactOn(face)
            foot(along, face.surface, beside.point(beside.parameter(at)), span)
        }
        return Band(along, from, to, faces, Ruled(first, second))
    }

    /** The cut on [surface] at the chamfer's distance from [along]'s edge, on the side [towards] lies. */
    private fun foot(along: Ending, surface: Surface, towards: Vec3, span: ClosedFloatingPointRange<Double>): NormalFoot {
        val curve = along.edge.curve
        val side = if (((surface.gradient(at) cross curve.derivative(corner(along))) dot (towards - at)) > 0.0) 1.0 else -1.0
        return NormalFoot(curve, surface, along.size, side, span)
    }

    private fun timeOf(band: Band, place: Place) = if (place.off == 0.0) corner(band.along) else place.t

    private fun pointAt(place: Place, side: Int, change: Change, bands: List<Band>): Vec3 {
        if (change.place.off == place.off) return change.point
        val band = bands.first { it.from === place || it.to === place }
        return (if (side == 0) band.surface.first else band.surface.second).point(timeOf(band, place))
    }
}
