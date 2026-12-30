package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/**
 * The corner a rolling ball leaves where every edge at a vertex of planar faces is filleted but the fillets' balls meet
 * at no one point. The ball's centre keeps within the faces' planes moved in by the radius; near the vertex those
 * planes bound a cap whose corners each touch three faces and whose ridges run where two faces' fillets would. The ball
 * leaves a sphere patch round each corner, a cylinder along each ridge between faces that do not meet at the vertex, and
 * each fillet ends on the patch at its ridge's corner: the opening of the solid by the ball, every piece exact.
 */
internal class RollingCorner(
    private val vertex: Vertex,
    private val blended: List<Sweep>,
    private val faces: List<Face>,
    private val radius: Double,
    private val names: (List<Face>) -> FaceName,
    private val tolerance: Tolerance,
) {
    private val convex = blended.first().convex
    private val inward = if (convex) -1.0 else 1.0
    private val normals = faces.map(::outwardNormal)
    private val planes = faces.indices.map {
        Plane(Frame.fromZ(planeOf(faces[it]).frame.origin + normals[it] * (inward * radius), normals[it]))
    }

    /** How far [p] lies outside the cap across plane [index]; zero on it. */
    private fun beyond(p: Vec3, index: Int): Double = -inward * planes[index].signedDistance(p)

    /** The cap's corners: points where three moved planes meet inside every other, each with the faces whose planes pass through it. */
    val centres: List<Pair<Vec3, List<Int>>> = collectCentres().map { p ->
        p to faces.indices.filter { abs(beyond(p, it)) <= tolerance.linear }
    }

    private fun collectCentres(): List<Vec3> {
        val kept = ArrayList<Vec3>()
        for (i in faces.indices) {
            for (j in i + 1 until faces.size) {
                addCentresFor(i, j, kept)
            }
        }
        return kept
    }

    private fun addCentresFor(i: Int, j: Int, kept: MutableList<Vec3>) {
        val cross = normals[i] cross normals[j]
        for (k in j + 1 until faces.size) {
            if (abs(cross dot normals[k]) <= tolerance.angular) continue
            val p = meet(planes[i], planes[j], planes[k])
            if (insideCap(p) && kept.none { it.distanceTo(p) <= tolerance.linear }) kept.add(p)
        }
    }

    private fun insideCap(p: Vec3): Boolean {
        for (m in faces.indices) {
            if (beyond(p, m) > tolerance.linear) return false
        }
        return true
    }

    /** Where the ball at corner [c] touches face [i]. */
    private val feet: Map<Pair<Int, Int>, Vertex> by lazy {
        centres.indices.flatMap { c ->
            centres[c].second.map { i -> (i to c) to Vertex(centres[c].first - normals[i] * (inward * radius)) }
        }.toMap()
    }

    /** The arc where the ridge between faces i and j ends at corner c: a great circle of the ball square to the ridge. */
    private val arcs: Map<Triple<Int, Int, Int>, Edge> by lazy {
        centres.indices.flatMap { c ->
            val (i, j, k) = centres[c].second
            listOf(i to j, j to k, i to k).map { (a, b) ->
                val circle = Circle(Frame.fromZ(centres[c].first, normals[a] cross normals[b]), radius)
                Triple(a, b, c) to along(circle, feet.getValue(a to c), feet.getValue(b to c), vertex.position)
            }
        }.toMap()
    }

    private fun arc(i: Int, j: Int, c: Int): Edge = arcs.getValue(Triple(minOf(i, j), maxOf(i, j), c))

    private fun index(face: Face): Int = faces.indexOfFirst { it === face }

    fun joint(): Joint {
        if (centres.any { it.second.size != CORNER_FACES }) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a rolling ball touching four or more faces at one corner of a larger cap is not built yet",
                listOf(vertex.position),
                faces.map(Face::name),
            )
        }
        val ends = blended.associateWith { sweep ->
            val pair = listOf(index(sweep.forward), index(sweep.backward))
            centres.indices.singleOrNull { centres[it].second.containsAll(pair) }
                ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "a fillet meets a rolling ball's cap at no one corner", listOf(vertex.position))
        }
        val filleted = blended.map { setOf(index(it.forward), index(it.backward)) }.toSet()
        val strips = faces.indices.flatMap { i -> (i + 1 until faces.size).map { j -> i to j } }
            .filter { (i, j) -> setOf(i, j) !in filleted }
            .mapNotNull { (i, j) ->
                centres.indices.filter {
                    centres[it].second.containsAll(listOf(i, j))
                }.takeIf { it.size == 2 }?.let { (from, to) -> Strip(i, j, from, to) }
            }
        return Joint(
            contacts = blended.flatMap { sweep ->
                listOf(sweep.forward, sweep.backward).map { face ->
                    (sweep.edge to face) to
                        feet.getValue(index(face) to ends.getValue(sweep))
                }
            }.toMap(),
            links = faces.indices.associate { i -> faces[i] to strips.mapNotNull { it.onFaces[i] } }.filterValues { it.isNotEmpty() },
            blendEnds = blended.associate { sweep ->
                sweep.edge to
                    listOf(arc(index(sweep.forward), index(sweep.backward), ends.getValue(sweep)))
            },
            corners = centres.indices.map(::patch) + strips.map(Strip::face),
        )
    }

    /** The cylinder along the ridge where faces [i] and [k] would meet, between cap corners [from] and [to]. */
    private inner class Strip(i: Int, k: Int, from: Int, to: Int) {
        val onFaces: Map<Int, Edge> = listOf(i, k).associateWith { face -> segment(feet.getValue(face to from), feet.getValue(face to to)) }

        val face: Face = run {
            val start = centres[from].first
            val middle = ((feet.getValue(i to from).position - start) + (feet.getValue(k to from).position - start)).normalized()
            val cylinder = Cylinder(Frame.fromZ(start, normals[i] cross normals[k], -middle), radius)
            val loop = closedLoop(onFaces.values.toList() + arc(i, k, from) + arc(i, k, to), cylinder, convex)
            Face(cylinder, convex, listOf(loop), names(listOf(faces[i], faces[k])))
        }
    }

    /** The sphere patch round cap corner [c], between the arcs where its three ridges end. */
    private fun patch(c: Int): Face {
        val (centre, touching) = centres[c]
        val (i, j, k) = touching
        val bounds = listOf(arc(i, j, c), arc(j, k, c), arc(i, k, c))
        val middle = (touching.map { feet.getValue(it to c).position }.reduce(Vec3::plus) / touching.size.toDouble() - centre).normalized()
        val sphere = Sphere(Frame.fromZ(centre, middle.anyPerpendicular(), -middle), radius)
        return Face(sphere, convex, listOf(closedLoop(bounds, sphere, convex)), names(touching.map(faces::get)))
    }

    private companion object {
        const val CORNER_FACES = 3
    }
}
