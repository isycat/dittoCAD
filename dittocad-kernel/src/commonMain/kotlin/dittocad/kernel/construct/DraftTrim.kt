package dittocad.kernel.construct

import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.signedDistance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withEdges
import kotlin.math.abs
import dittocad.kernel.boolean.settled as settledCorners

// Where a fitted rim parts from its true intersection the two cuts bound a short piece of the file's edge.
internal class DraftTrim(from: Body, private val made: Body, private val placed: Face, private val fit: Tolerance) {
    private val fitted = placed.edges.filter { it.curve is BSplineCurve }.associateWith { it.curve }
    private val curves = fitted.values.toSet()

    private val source = fitted.keys.associateWith { edge ->
        val wall = made.facesOn(edge).singleOrNull { it !== placed }
        val original = wall?.let { from.facesAnswering(it.name).singleOrNull() }
        original?.edges?.singleOrNull { it.curve == edge.curve && it.start <= edge.start && it.end >= edge.end }
    }
    private val limits = fitted.keys.associate { edge -> edge.curve to maxOf(fit.linear, made.gap(edge)) }

    private fun Body.gap(edge: Edge) = maxOf(edge.endGap, facesOn(edge).maxOf { it.strays[edge] ?: 0.0 })

    class Ends(val curves: Map<Edge, Curve>, val corners: Map<Vertex, Vec3>)

    fun on(surface: Surface): Ends? = tried {
        if (curves.size != fitted.size) return@tried null
        val corners = linkedMapOf<Vertex, Vec3>()
        for (edge in fitted.keys) {
            val ends = position(edge, surface) ?: return@tried null
            if (ends.keys.any { it in corners }) return@tried null
            corners += ends
        }
        Ends(fitted, corners)
    }

    // The intersection settles a loose corner, then the subtraction splits the same file edge there and settles it again.
    fun finished(changes: Map<Face, List<Face>>): Map<Face, List<Face>>? = tried {
        if (fitted.isEmpty()) return@tried changes
        val faces = changes.keys.toList()
        val local = Body(faces.map { changes.getValue(it).single() })
        val first = local.settle() ?: return@tried null
        val split = first.splitAtCorners() ?: return@tried null
        val result = split.settle() ?: return@tried null
        if (!result.keepsGaps()) return@tried null
        faces.indices.associate { faces[it] to listOf(result.faces[it]) }
    }

    private fun Body.keepsGaps(): Boolean {
        val edges = fittedEdges()
        return limits.all { (curve, limit) ->
            val edge = edges[curve]?.singleOrNull() ?: return@all false
            gap(edge) <= limit
        }
    }

    private fun Body.facesIncident(v: Vertex): List<Face> = edgesEnding(v).flatMap(::facesOn).distinct()

    private fun Body.corners(): Set<Vertex>? = tried {
        val face = facesCalled(placed.name).singleOrNull() ?: return@tried null
        val byCurve = face.edges.groupBy { it.curve }
        curves.mapTo(LinkedHashSet()) { curve ->
            val edge = byCurve[curve]?.singleOrNull() ?: return@tried null
            val ends = listOf(edge.startVertex, edge.endVertex)
            ends.singleOrNull { facesIncident(it).size > 2 } ?: return@tried null
        }
    }

    private fun Body.settle(): Body? = corners()?.let { settledCorners(this, emptyMap(), it).first }

    private fun Body.splitAtCorners(): Body? = tried {
        val ends = corners() ?: return@tried null
        val trims = ends.flatMap(::edgesEnding).distinct().filter { it.curve in curves }
        val moved = trims.associateWith { edge ->
            val from = if (edge.startVertex in ends) edge.curve.parameter(edge.startVertex.position) else edge.start
            val to = if (edge.endVertex in ends) edge.curve.parameter(edge.endVertex.position) else edge.end
            if (from >= to) return@tried null
            Edge(edge.curve, from, to, edge.startVertex, edge.endVertex) to false
        }
        Body(faces.map { if (it.edges.any(moved::containsKey)) it.withEdges(moved) else it })
    }

    fun matches(preview: Body, expected: Body): Boolean {
        val trial = preview.fittedEdges()
        val full = expected.fittedEdges()
        if (trial.keys != curves || full.keys != curves) return false
        return curves.all { curve ->
            val a = trial.getValue(curve).singleOrNull() ?: return@all false
            val b = full.getValue(curve).singleOrNull() ?: return@all false
            a.startVertex.position.distanceTo(b.startVertex.position) <= fit.linear &&
                a.endVertex.position.distanceTo(b.endVertex.position) <= fit.linear
        }
    }

    private fun Body.fittedEdges() =
        facesCalled(placed.name).singleOrNull()?.edges.orEmpty().filter { it.curve is BSplineCurve }.groupBy { it.curve }

    private fun position(edge: Edge, surface: Surface): Map<Vertex, Vec3>? = tried {
        val original = source[edge] ?: return@tried null
        val curve = edge.curve as BSplineCurve
        val wall = made.facesOn(edge).singleOrNull { it !== placed } ?: return@tried null
        if (wall.surface !is Plane) return@tried null
        val both = listOf(edge.startVertex, edge.endVertex)
        val split = both.singleOrNull { made.facesIncident(it).size == 2 } ?: return@tried null
        val corner = both.single { it !== split }
        val third = made.facesIncident(corner).singleOrNull { it !== placed && it !== wall } ?: return@tried null
        val supports = listOf(surface, wall.surface, third.surface)
        val crossing = settled(supports, split.position)
        if (!crossing.isFinite || supports.any { abs(it.signedDistance(crossing)) > fit.linear }) return@tried null
        if (!sameSide(curve, split.position, crossing, surface)) return@tried null
        val contact = curveSurfaceContact(curve, original.start, original.end, surface, fit)
        val at = contact.parameters.singleOrNull() ?: return@tried null
        val rim = curve.point(at)
        if (((crossing - rim) dot (split.position - corner.position)) <= 0.0) return@tried null
        mapOf(split to crossing, corner to rim)
    }

    private fun sameSide(curve: Curve, split: Vec3, crossing: Vec3, surface: Surface): Boolean {
        val before = placed.surface.signedDistance(curve.point(curve.parameter(split)))
        val after = surface.signedDistance(curve.point(curve.parameter(crossing)))
        return abs(before) > fit.linear && abs(after) > fit.linear && before * after > 0.0
    }
}
