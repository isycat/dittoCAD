package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.ConicalSpiral
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.PI

/**
 * What a blend along [edge] between [first] and [second] offers its ends: its contact on each face, its surface and its
 * size, and whether it is [flat], a chamfer, or round.
 */
internal class Ending(
    val edge: Edge,
    val first: Face,
    val second: Face,
    val contactOn: (Face) -> Curve,
    val surface: Surface,
    val size: Double,
    val flat: Boolean = false,
)

internal val Rim.ending: Ending get() = Ending(edge, plane, wall, {
    if (it ===
        plane
    ) {
        planeCircle
    } else {
        wallCircle
    }
}, surface, size, section is Section.Flat)

internal val RollingBall.ending: Ending get() = Ending(edge, first, second, ::contactOn, surface, size)

internal val Sweep.ending: Ending get() = Ending(edge, forward, backward, ::contact, surface, section.size, section is Section.Flat)

internal val VaryingSweep.ending: Ending get() = Ending(edge, forward, backward, ::contact, surface, size)

internal val ChamferBand.ending: Ending get() = Ending(edge, first, second, ::contactOn, surface, distance, flat = true)

internal val VaryingRim.ending: Ending get() = Ending(edge, plane, wall, ::contactOn, surface, size)

/**
 * A blend ending at a corner where a third face meets its two: its surface runs on to the third face and ends where
 * that face's surface cuts it, and each contact where it crosses the third face; the third face's edges with the blend's
 * two faces end there. A chamfer is cut along its rulings, so its contacts end where that cut does.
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
            remedy = "blend the edges it runs on into as well: the whole tangent chain",
        )
    }
    val between = { a: Face, b: Face ->
        turns.flatMap { listOf(it.arriving.edge, it.leaving.edge) }.distinct().single { edge ->
            turns.count { (it.arriving.edge === edge || it.leaving.edge === edge) && (it.face === a || it.face === b) } == 2
        }
    }
    val near = vertex.position
    val across = (ending.surface as? Ruled)?.let { SectionAcross(it, z.surface, it.first.parameter(near), 0.0, 1.0) }
    val ends = listOf(ending.first, ending.second).associateWith { face ->
        Vertex(
            across?.point(if (face === ending.first) 0.0 else 1.0)
                ?: crossingNear(ending.contactOn(face), z.surface, near, ending.size, tolerance),
        )
    }
    val cap = along(
        across ?: capCurve(ending, z.surface, ends.getValue(ending.first).position to ends.getValue(ending.second).position, tolerance),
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

/**
 * Where a blend's surface is cut by the face it ends on, between its contacts' [ends] there: a canal's across its circles,
 * since nothing is proven to cross it yet; others where the surfaces meet.
 */
private fun capCurve(ending: Ending, cutter: Surface, ends: Pair<Vec3, Vec3>, tolerance: Tolerance): Curve {
    val canal = (ending.surface as? Pipe)?.takeIf { it.rate != 0.0 }
        ?: return sectionNear(ending.surface, cutter, ends.first, ending.size, tolerance, ends.toList())
    val from = canal.parameters(ends.first).y
    val to = from + wrapped(canal.parameters(ends.second).y - from, -PI, TWO_PI)
    return SectionAcross(canal, cutter, canal.spine.parameter(ends.first), from, to)
}

/** Where [curve] crosses [surface] nearest [near]: over a whole turn of a closed curve, or within [size] times a reach of [near]. */
internal fun crossingNear(curve: Curve, surface: Surface, near: Vec3, size: Double, tolerance: Tolerance): Vec3 {
    val reach = curve.parameter(near).let { it - size * CROSSING_REACH to it + size * CROSSING_REACH }
    // A contact round a spiral of centres runs only as far as the spiral does.
    val spiral = ((curve as? ContactCurve)?.spine as? ConicalSpiral)?.span
    val (from, to) = curve.period?.let { 0.0 to it }
        ?: spiral?.let { maxOf(it.start, reach.first) to minOf(it.endInclusive, reach.second) }
        ?: reach
    return curveSurfaceContact(curve, from, to, surface, tolerance).parameters.map(curve::point).minByOrNull { it.distanceTo(near) }
        ?: fail(
            FailureKind.INVALID_INPUT,
            "a blend's contact does not reach the face at its corner",
            listOf(near),
            remedy = "use a smaller radius",
        )
}

/**
 * The branch of the curve where [surface] meets [other], found within a few [size]s of [near], that passes nearest
 * every point of [through]: the ends an edge is about to be laid between. Where the surfaces touch, as two fillets of
 * one face do where their contacts cross, several branches leave the touching point, and only the one that runs on to
 * the other end is the curve between the two; the nearest to one end alone may be any of them.
 */
internal fun sectionNear(
    surface: Surface,
    other: Surface,
    near: Vec3,
    size: Double,
    tolerance: Tolerance,
    through: List<Vec3> = listOf(near),
): Curve {
    val box = Vec3(1.0, 1.0, 1.0) * (size * SECTION_REACH)
    val meeting = intersect(surface, other, tolerance, Aabb(near - box, near + box))
    val off = { curve: Curve -> through.maxOf { curve.point(curve.parameter(it)).distanceTo(it) } }
    return (meeting as? SurfaceIntersection.Curves)?.curves?.minByOrNull(off) ?: fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a blend surface does not cross the face at its corner",
        listOf(near),
    )
}

private const val CORNER_FACES = 3
private const val CROSSING_REACH = 1000.0
private const val SECTION_REACH = 4.0
