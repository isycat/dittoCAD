package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.splineBase
import dittocad.kernel.geometry.touchingCurves
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.holds
import kotlin.math.abs
import kotlin.math.ulp

// A first search indexes the source. Its next closure inherits the index with its changed faces.
private class ClosureSupports(whole: Body, private val body: Body) {
    private val indexed = if (body.supportsHeld.isInitialized()) body else whole
    private val pieces = indexed.supportsHeld.value
    private val added = if (body === indexed) emptyList() else body.facesSince(indexed)

    fun between(first: Surface, second: Surface): List<Edge> {
        val a = pieces[first]
        val b = pieces[second]
        val from = if (a.size <= b.size) first else second
        val candidates = if (a.size <= b.size) a else b
        return (candidates.filter { it.surface === from && body.holds(it) } + added.filter { it.surface === from })
            .flatMap(Face::edges).distinct()
    }
}

/** How a corner is refused whose faces' offsets do not meet at one point. */
internal const val UNMET_CORNER = "the offsets of the faces round a corner do not meet at one point"

/** How a corner is refused where no point is found on all its faces' surfaces. */
internal const val FACES_UNMET = "the faces round a corner do not meet at one point"

/** How a change is refused whose offset closes faces up or turns them inside out. */
internal const val OFFSETS_CLOSE = "an offset that closes faces up or turns them inside out is not built yet"

/**
 * Where the moved surfaces of a corner of [body] meet, where steps towards that point alone stall: beside a line two of
 * them touch along, which the faces that stay give as the edge [facesOf] has between them, and a search of the two
 * surfaces finds otherwise, within the time [going] allows. [Resurfacing]'s corners are placed through it.
 */
internal class SurfaceMeetings(
    private val body: Body,
    private val facesOf: Map<Edge, List<Face>>,
    private val tolerance: Tolerance,
    source: Body? = null,
    private val going: () -> Boolean,
) {
    private val matching by lazy { source?.let { ClosureSupports(it, body) } }

    var linesSought = 0L
        private set

    fun meetingOf(on: List<Surface>, near: Vec3): Vec3 {
        val meets = { at: Vec3 -> on.all { abs(it.signedDistance(at)) <= tolerance.linear } }
        // Two of them may touch along a line, as a flat face along a cone, which the third crosses at the cone's point:
        // steps towards where all three meet stall beside that line, so the point is taken on it.
        val found = meetingSteps(on, near, MEETING_STEPS).takeIf(meets) ?: onTouching(on, near)?.takeIf(meets)
            ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, FACES_UNMET, listOf(near))
        return within(whereTouchingLinesCross(on, found)?.takeIf(meets) ?: found, near)
    }

    /**
     * Where the edges two pairs of [on] touch along cross, nearest [near]: three faces that all touch there, as two
     * rounds running out on one flat face where their rims cross, lie within the resolution of each other a long way
     * round that point, and only the lines they touch along say where it is. Null where fewer than two pairs touch
     * along an edge of the body.
     */
    private fun whereTouchingLinesCross(on: List<Surface>, near: Vec3): Vec3? {
        val gradients = on.map { it.gradient(near).normalized() }
        val lines = on.indices.flatMap { i -> (i + 1 until on.size).map { i to it } }
            .filter { (i, j) -> (gradients[i] cross gradients[j]).length <= NEAR_TOUCHING }
            .mapNotNull { (i, j) -> edgeBetween(on[i], on[j], near) }
        return lines.takeIf { it.size >= 2 }?.let { crossingOf(it[0], it[1], near, tolerance) }
    }

    /**
     * [found], where faces that met [near] now meet, if it can be told to lie on them as nearly as the tolerance asks.
     * Faces a hair off parallel meet so far off that the numbers there are spaced wider than the tolerance: no corner
     * is known to lie there, and none is made.
     */
    fun within(found: Vec3, near: Vec3): Vec3 =
        if (found.length.ulp > tolerance.linear) fail(FailureKind.UNSUPPORTED_GEOMETRY, UNMET_CORNER, listOf(near)) else found

    /**
     * The corner where two of the [moved] surfaces, which crossed before the move ([normals] apart), now touch near
     * [near]: steps towards it slow to a crawl along the line they touch on, so it is taken on that line itself, where
     * the first other surface crosses it. [start] is where the corner would lie had its faces only been carried along
     * their normals. With [smoothToo], two that met smoothly before and still touch count as well. Null where no two
     * of them touch so.
     */
    fun touchingMeeting(normals: List<Vec3>, moved: List<Surface>, near: Vec3, start: Vec3, smoothToo: Boolean): Vec3? {
        val gradients = moved.map { it.gradient(near) }
        // Two that met smoothly before may stand here too: where a face between them and a third closed up, the corner
        // starts beside the line they touch on, and the steps towards it have stopped short of the surfaces.
        val apart = (near - start).length > tolerance.linear && moved.any { abs(it.signedDistance(near)) > tolerance.linear }
        val pair = moved.indices.flatMap { i -> (i + 1 until moved.size).map { i to it } }.firstOrNull { (i, j) ->
            val crossed = (normals[i] cross normals[j]).length > SMOOTH
            (crossed || apart || smoothToo) && (gradients[i] cross gradients[j]).length <= NEAR_TOUCHING
        }
        val other = moved.indices.firstOrNull { it != pair?.first && it != pair?.second }?.let(moved::get)
        return if (pair == null || other == null) {
            null
        } else {
            touchingLine(moved[pair.first], moved[pair.second], near)?.let { crossingNear(it, other, near) }
        }
    }

    /** Where the third of [moved] crosses the curve along which the other two touch, nearest [near]; null where no two touch. */
    fun onTouching(moved: List<Surface>, near: Vec3): Vec3? = moved.indices.firstNotNullOfOrNull { third ->
        val (a, b) = moved.filterIndexed { index, _ -> index != third }
        val other = moved[third]
        tried { touchingLine(a, b, near) }?.let { crossingNear(it, other, near) }
    }

    /**
     * Where [other] crosses the [line] two surfaces touch along, nearest [near], within the reach a touching line is
     * searched over: a line that runs level with [other], as where a flat face and a round along the same axis touch
     * beside a third flat face along that axis too, meets it, if anywhere, unboundedly far off, where no corner is.
     */
    private fun crossingNear(line: Curve, other: Surface, near: Vec3): Vec3? =
        crossingOn(line, other, near, MEETING_STEPS)?.takeIf { it.distanceTo(near) <= body.bounds.size.length }

    /**
     * The curve [first] and [second] touch along nearest [near], if they touch. Two faces that both stay touch along
     * the edge the body has between them, and nothing is searched for it: a search for where a round touches the face
     * it runs out on took nine tenths of a pull on a file's plate.
     */
    private fun touchingLine(first: Surface, second: Surface, near: Vec3): Curve? {
        linesSought++
        edgeBetween(first, second, near)?.let { return it }
        // A pipe a fillet rolled along a curved edge is no more found by a search than a file's B-spline is: each point of
        // it is found from its spine, a traced curve, and a search over the body for where it touches another is long.
        if (listOf(first, second).any { it.splineBase != null || it is Pipe }) return null
        val reach = body.bounds.size.length
        val region = Aabb(near - Vec3(reach, reach, reach), near + Vec3(reach, reach, reach))
        return touchingCurves(first, second, tolerance, region, going).minByOrNull { it.point(it.parameter(near)).distanceTo(near) }
    }

    /**
     * The curve of the edge nearest [near] between two faces that stay on [first] and [second]; none where either has
     * moved. For a B-spline a file brings it is the only line there is: the surface ends where its face does, and past
     * that rim its slope is carried on, along the face beside it, so the two lie on each other all the way out and
     * touch along no one line a search of the surfaces could settle on.
     */
    private fun edgeBetween(first: Surface, second: Surface, near: Vec3): Curve? {
        val edges = matching?.between(first, second) ?: body.edges
        val matches = edges.filter { edge ->
            val on = facesOf.getValue(edge)
            on.any { it.surface === first } && on.any { it.surface === second }
        }
        // Disconnected pieces can share both surfaces. Equal distances favour the first edge of the complete solid.
        val ordered = if (matching == null || matches.size < 2) matches else matches.sortedWith(body.inEdgeOrder)
        return ordered.minByOrNull { it.curve.point(it.curve.parameter(near)).distanceTo(near) }?.curve
    }

    private companion object {
        /** How far apart two unit normals may be for their faces to meet smoothly. */
        const val SMOOTH = SMOOTH_NORMALS
        const val MEETING_STEPS = 12

        /** How near parallel, as a sine, two surfaces' normals are where a move has brought them to touch. */
        const val NEAR_TOUCHING = 1e-2
    }
}
