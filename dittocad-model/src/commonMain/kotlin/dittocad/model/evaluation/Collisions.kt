package dittocad.model.evaluation

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.locate
import dittocad.model.document.Document
import dittocad.model.document.PartId

/**
 * Whether parts moving run into others, found quickly enough to ask at every step of a motion: points along each edge
 * and across each face of one part's bodies found inside another's, either way round; then, where [Meshes] are given,
 * their meshes crossing deeper than twice the meshes' tolerance, which finds a sliver passing between those points. A
 * part touching another, resting on it or fitting round it is no collision.
 */
object Collisions {
    /** Each body's mesh, [of] the part it is in, made within [tolerance] millimetres of its faces; null where none is made. */
    class Meshes(val tolerance: Double, val of: (PartId, Body) -> BodyMesh?)

    /**
     * The first pair of [document]'s parts, one of them [moving], placed as the document says and made as [bodiesOf]
     * gives them, where one's edges run inside the other's bodies; pairs in [already] are left out, as where they were
     * so when the motion began; [meshes] where their meshes are to be asked too. Null where none do.
     */
    fun first(
        document: Document,
        bodiesOf: (PartId) -> Collection<Body>,
        moving: Set<PartId>,
        already: Set<Set<PartId>> = emptySet(),
        meshes: Meshes? = null,
    ): Pair<PartId, PartId>? {
        val ids = document.parts.map { it.id }
        val placed = ids.associateWith { Joining.placementOf(document, it) }
        val boxes = ids.associateWith { id -> bodiesOf(id).map { Interference.placedBox(it.bounds, placed.getValue(id)) } }
        return moving.asSequence().flatMap { one -> ids.asSequence().filter { it != one }.map { one to it } }
            .filter { (one, other) -> setOf(one, other) !in already }
            .firstOrNull { (one, other) ->
                boxes.getValue(one).any { a -> boxes.getValue(other).any { a.overlaps(it) } } &&
                    (
                        runsInto(bodiesOf(one), placed.getValue(one), bodiesOf(other), placed.getValue(other)) ||
                            runsInto(bodiesOf(other), placed.getValue(other), bodiesOf(one), placed.getValue(one)) ||
                            (meshes != null && meshesCross(meshes, one to placed.getValue(one), other to placed.getValue(other), bodiesOf))
                        )
            }
    }

    /** Whether a mesh of [one]'s bodies crosses one of [other]'s, each part with its placement, as [meshes] gives them. */
    private fun meshesCross(
        meshes: Meshes,
        one: Pair<PartId, Transform>,
        other: Pair<PartId, Transform>,
        bodiesOf: (PartId) -> Collection<Body>,
    ): Boolean {
        val into = other.second.inverse() after one.second
        val crossings = crossingsFor(meshes.tolerance)
        val back = into.inverse()
        return bodiesOf(one.first).any { body ->
            val box = Interference.placedBox(body.bounds, into)
            val mesh = meshes.of(one.first, body)
            mesh != null && bodiesOf(other.first).any { theirs ->
                val inBoth = { point: Vec3 -> theirs.bounds.contains(point) && inside(theirs, point) && inside(body, back.point(point)) }
                theirs.bounds.overlaps(box) && meshes.of(other.first, theirs)?.let { crossings.cross(mesh, into, it, inBoth) } == true
            }
        }
    }

    /** How many pairs of triangles have been compared for meshes crossing, the work counted. */
    val trianglePairsAsked: Int get() = crossings.values.sumOf { it.pairsAsked }

    private fun crossingsFor(tolerance: Double) = crossings.getOrPut(tolerance) { MeshCrossings(2 * tolerance) }

    private val crossings = HashMap<Double, MeshCrossings>()

    /** Every pair of [document]'s parts, one of them [of], placed as it says, where one's edges run inside the other's bodies. */
    fun pairs(
        document: Document,
        bodiesOf: (PartId) -> Collection<Body>,
        of: Set<PartId> = document.parts.map { it.id }.toSet(),
        meshes: Meshes? = null,
    ): Set<Set<PartId>> {
        val found = mutableSetOf<Set<PartId>>()
        while (true) {
            val next = first(document, bodiesOf, of, found, meshes) ?: return found
            found += setOf(next.first, next.second)
        }
    }

    /**
     * How many points have been asked whether they lie inside a body (work counted): only points within the body's own
     * box are asked, of bodies whose boxes, placed, meet.
     */
    var pointsAsked = 0
        private set

    /** Whether points along the edges and across the faces of [ones], placed by [at], lie inside any of [others], placed by [theirs]. */
    private fun runsInto(ones: Collection<Body>, at: Transform, others: Collection<Body>, theirs: Transform): Boolean {
        val into = theirs.inverse() after at
        return ones.any { body ->
            val box = Interference.placedBox(body.bounds, into)
            val near = others.filter { it.bounds.overlaps(box) }
            near.isNotEmpty() && samplesOf(body).any { sample ->
                val point = into.point(sample)
                near.any { other -> other.bounds.contains(point) && inside(other, point) }
            }
        }
    }

    /**
     * Points of [body]'s boundary to ask: along each edge, and a grid across each face within it, kept for the body (a
     * body an evaluation gives back unchanged is the same object), the last few hundred bodies asked about.
     */
    private fun samplesOf(body: Body): List<Vec3> = samples.getOrPut(body) {
        if (samples.size >= KEPT) samples.clear()
        val alongEdges = body.edges.flatMap { edge ->
            (0..SAMPLES).map { edge.curve.point(edge.start + (edge.end - edge.start) * it / SAMPLES) }
        }
        alongEdges + body.faces.flatMap(::acrossFace)
    }

    private val samples = HashMap<Body, List<Vec3>>()

    /** A grid of points across [face], within its edges, spread over the parameters its edges reach. */
    private fun acrossFace(face: Face): List<Vec3> {
        val reached = face.edges.flatMap { edge ->
            (0..SAMPLES).map { face.surface.parameters(edge.curve.point(edge.start + (edge.end - edge.start) * it / SAMPLES)) }
        }
        if (reached.isEmpty()) return emptyList()
        val (u0, u1) = reached.minOf { it.x } to reached.maxOf { it.x }
        val (v0, v1) = reached.minOf { it.y } to reached.maxOf { it.y }
        return (1 until GRID).flatMap { i ->
            (1 until GRID).map { j -> face.surface.point(Vec2(u0 + (u1 - u0) * i / GRID, v0 + (v1 - v0) * j / GRID)) }
        }.filter { point -> runCatching { face.locate(point, Tolerance.DEFAULT) == Containment.INSIDE }.getOrDefault(false) }
    }

    // A point the kernel cannot place (every ray grazing) is taken as not inside: a motion is never stopped by doubt.
    @Suppress("SwallowedException", "TooGenericExceptionCaught")
    private fun inside(body: Body, point: Vec3): Boolean = try {
        pointsAsked++
        body.locate(point, Tolerance.DEFAULT) == Containment.INSIDE
    } catch (_: RuntimeException) {
        false
    }

    // Points asked along each edge, both ends among them; a face's grid this many steps each way; bodies' points kept.
    private const val SAMPLES = 4
    private const val GRID = 4
    private const val KEPT = 512
}
