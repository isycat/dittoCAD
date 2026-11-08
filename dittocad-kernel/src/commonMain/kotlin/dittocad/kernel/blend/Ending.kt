package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex

/** What a blend along [edge] between [first] and [second] offers its ends: its contact on each face, its surface and its size. */
internal class Ending(
    val edge: Edge,
    val first: Face,
    val second: Face,
    val contactOn: (Face) -> Curve,
    val surface: Surface,
    val size: Double,
)

internal val Rim.ending: Ending get() = Ending(edge, plane, wall, { if (it === plane) planeCircle else wallCircle }, surface, size)

internal val RollingBall.ending: Ending get() = Ending(edge, first, second, ::contactOn, surface, size)

internal val VaryingSweep.ending: Ending get() = Ending(edge, forward, backward, ::contact, surface, size)

/**
 * A blend ending at a corner where a third face meets its two: its surface runs on to the third face and ends where
 * that face's surface cuts it, and each contact where it crosses the third face; the third face's edges with the blend's
 * two faces end there.
 */
internal fun cutEnd(vertex: Vertex, ending: Ending, turns: List<Turn>, faces: List<Face>, tolerance: Tolerance): Joint {
    if (faces.size != CORNER_FACES || turns.size != CORNER_FACES) {
        fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "a blend on a curved edge ending where ${faces.size} faces meet is not built yet",
            listOf(vertex.position),
            faces.map(Face::name),
        )
    }
    val z = faces.single { it !== ending.first && it !== ending.second }
    val smooth = listOf(ending.first, ending.second).any {
        (it.normalAt(vertex.position) cross z.normalAt(vertex.position)).length <=
            tolerance.angular
    }
    if (smooth) {
        fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "a blend ending where its edge runs on smoothly into an edge not blended is not built yet",
            listOf(vertex.position),
            faces.map(Face::name),
        )
    }
    val between = { a: Face, b: Face ->
        turns.flatMap { listOf(it.arriving.edge, it.leaving.edge) }.distinct().single { edge ->
            turns.count { (it.arriving.edge === edge || it.leaving.edge === edge) && (it.face === a || it.face === b) } == 2
        }
    }
    val near = vertex.position
    val ends = listOf(ending.first, ending.second).associateWith {
        Vertex(crossingNear(ending.contactOn(it), z.surface, near, ending.size, tolerance))
    }
    val cap =
        along(
            sectionNear(ending.surface, z.surface, near, ending.size, tolerance),
            ends.getValue(ending.first),
            ends.getValue(ending.second),
            near,
        )
    return Joint(
        ends = mapOf(between(ending.first, z) to ends.getValue(ending.first), between(ending.second, z) to ends.getValue(ending.second)),
        contacts = ends.mapKeys { (face, _) -> ending.edge to face },
        links = mapOf(z to listOf(cap)),
        blendEnds = mapOf(ending.edge to listOf(cap)),
    )
}

/** Where [curve] crosses [surface] nearest [near]: over a whole turn of a closed curve, or within [size] times a reach of [near]. */
private fun crossingNear(curve: Curve, surface: Surface, near: Vec3, size: Double, tolerance: Tolerance): Vec3 {
    val (from, to) = curve.period?.let { 0.0 to it }
        ?: curve.parameter(near).let { it - size * CROSSING_REACH to it + size * CROSSING_REACH }
    return curveSurfaceContact(curve, from, to, surface, tolerance).parameters.map(curve::point).minByOrNull { it.distanceTo(near) }
        ?: fail(
            FailureKind.INVALID_INPUT,
            "a blend's contact does not reach the face at its corner",
            listOf(near),
            remedy = "use a smaller radius",
        )
}

/** The branch of the curve where [surface] meets [other] passing nearest [near], found within a few [size]s of it. */
internal fun sectionNear(surface: Surface, other: Surface, near: Vec3, size: Double, tolerance: Tolerance): Curve {
    val box = Vec3(1.0, 1.0, 1.0) * (size * SECTION_REACH)
    val meeting = intersect(surface, other, tolerance, Aabb(near - box, near + box))
    return (meeting as? SurfaceIntersection.Curves)?.curves?.minByOrNull { it.point(it.parameter(near)).distanceTo(near) } ?: fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a blend surface does not cross the face at its corner",
        listOf(near),
    )
}

private const val CORNER_FACES = 3
private const val CROSSING_REACH = 1000.0
private const val SECTION_REACH = 4.0
