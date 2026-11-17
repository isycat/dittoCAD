package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/**
 * Three chamfers of one kind at a corner of three faces, any of them curved or on curved edges: on each face the two
 * chamfers that cut it cross where their contacts do, and the three chamfer surfaces meet at one point above the
 * corner, found by Newton's method from the middle of those crossings. Each pair of chamfers meets in a ridge from its
 * crossing to that point, the branch of their surfaces' meeting through both, as three planar chamfers do in lines.
 */
internal class ChamferApex(
    private val vertex: Vertex,
    private val blends: List<Ending>,
    private val faces: List<Face>,
    private val tolerance: Tolerance,
) {
    private val names = faces.map(Face::name)
    private val size = blends.maxOf(Ending::size)

    private fun touching(face: Face) = blends.filter { it.first === face || it.second === face }

    fun joint(): Joint {
        val crossings = faces.associateWith { face ->
            val (a, b) = touching(face)
            Vertex(crossingNear(a.contactOn(face), b.contactOn(face), vertex.position, tolerance))
        }
        val start = crossings.values.fold(Vec3.ZERO) { sum, crossing -> sum + crossing.position } / crossings.size.toDouble()
        val top = Vertex(
            apex(start) ?: fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "chamfers at a corner whose surfaces do not meet at one point near it are not built yet",
                listOf(vertex.position),
                names,
            ),
        )
        if (vertex.position.distanceTo(top.position) <= tolerance.linear) {
            fail(FailureKind.INVALID_RESULT, "three chamfers meet at their corner's own vertex", listOf(vertex.position))
        }
        val ridges = faces.associateWith { face -> ridge(face, crossings.getValue(face), top) }
        return Joint(
            contacts = blends.flatMap { blend -> listOf(blend.first, blend.second).map { (blend.edge to it) to crossings.getValue(it) } }
                .toMap(),
            blendEnds = blends.associate { it.edge to listOf(ridges.getValue(it.first), ridges.getValue(it.second)) },
        )
    }

    /** The ridge between the two chamfers cutting [face], from their crossing on it to the [top] all three share. */
    private fun ridge(face: Face, crossing: Vertex, top: Vertex): Edge {
        val (a, b) = touching(face)
        val through = listOf(crossing.position, top.position)
        val curve = between(a.surface, b.surface, crossing.position, top.position, tolerance)
        if (through.any { curve.point(curve.parameter(it)).distanceTo(it) > tolerance.linear }) {
            fail(FailureKind.INVALID_RESULT, "two chamfers at a corner do not meet along one ridge", through, names)
        }
        return along(curve, crossing, top, vertex.position)
    }

    /** The point on all three chamfer surfaces, by Newton's method from [start]; null where it does not settle within a few sizes. */
    private fun apex(start: Vec3): Vec3? {
        val surfaces = blends.map(Ending::surface)
        val settled = (0 until APEX_STEPS).fold(start) { p, _ ->
            val (a, b, c) = surfaces.map { it.gradient(p) }
            val miss = Vec3(surfaces[0].signedDistance(p), surfaces[1].signedDistance(p), surfaces[2].signedDistance(p))
            val determinant = a dot (b cross c)
            if (abs(determinant) <= tolerance.angular) return null
            p - ((b cross c) * miss.x + (c cross a) * miss.y + (a cross b) * miss.z) / determinant
        }
        val fits = surfaces.all { abs(it.signedDistance(settled)) <= tolerance.linear }
        return settled.takeIf { fits && it.distanceTo(vertex.position) <= size * APEX_REACH }
    }

    private companion object {
        const val APEX_STEPS = 40
        const val APEX_REACH = 8.0
    }
}
