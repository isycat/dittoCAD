package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.wantedStill
import dittocad.kernel.diagnostics.whileWanted
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.interiorPoints
import kotlin.math.abs

/**
 * A flat face drafted so far that its plane leaves the face's own outline behind, as a narrow chamfer turned steep. A
 * piece swept from the outline and cut away or added stops there, and leaves a wall standing over each edge. Here the
 * plane runs on: into the body until it comes out, or outward until it meets the body again. Past an edge it stops
 * where the neighbour closes the piece off, at that neighbour's own surface carried on: one that rises from the face
 * where the piece is cut away, one that falls away from it where the piece is added. Along an edge the face runs
 * smoothly over it stops at a wall square to the face there, for that neighbour stays as it was.
 */
internal class DraftThrough(private val body: Body, private val face: Face, private val tolerance: Tolerance) {
    private val margin = face.bounds.size.length
    private val within = face.interiorPoints().firstOrNull()

    /** What betters [made], the draft of the face to [target]: the flat face's whole plane, or the round face's cone run on. */
    fun further(made: Body, target: Surface, targetForward: Boolean): Body? =
        instead(made, target, targetForward) ?: deeper(made, target, targetForward) ?: flattened(made, target, targetForward)

    /** [body] cut or filled along [target], the face's drafted surface, where [made], the same draft, left such walls, or null. */
    fun instead(made: Body, target: Surface, targetForward: Boolean): Body? {
        val flat = (target as? Plane)?.takeIf { face.surface is Plane && leavesWalls(made) } ?: return null
        return along(flat, targetForward)
            ?: throughCorner(flat)?.let { along(it, targetForward) }
            ?: DraftOutline(body, face, tolerance).across(flat, targetForward)
    }

    /**
     * [body] cut or filled along [target], the plane a round face is drafted to, as far as the faces beside
     * the face close the piece off, where that takes or adds another amount than [made], the same draft made another
     * way; null where it is the same, or no such piece is made.
     */
    private fun flattened(made: Body, target: Surface, targetForward: Boolean): Body? {
        val flat = (target as? Plane)?.takeIf { face.surface is Cone || face.surface is Cylinder } ?: return null
        val through = along(flat, targetForward) ?: return null
        val other = abs(MassProperties.of(made).volume - MassProperties.of(through).volume)
        return through.takeIf { other > tolerance.linear * margin * margin }
    }

    private fun along(flat: Plane, targetForward: Boolean): Body? {
        val cuts = holdsFace(flat, targetForward)
        if (!cuts && !holdsFace(flat, !targetForward)) return null
        val limits = face.edges.map { edge -> limitAt(edge, cuts) ?: return null }.filterIsInstance<Limit.At>()
        val all = listOf(Limit.At(flat, targetForward == cuts)) + limits
        return (if (cuts) cutWithin(all) else filledWithin(all))?.takeIf { BodyCheck.wholeSince(it, listOf(body), tolerance) }
    }

    /**
     * [flat] turned about the line it meets the face in, to pass through the corner of the body it passes nearest
     * within the tolerance: a part is written no finer than that, so the plane meant that corner, and a cut that misses
     * it leaves a strip narrower than the tolerance that no solid holds. Null where it passes no corner so.
     *
     * A stopgap: the subtraction fails on such a strip because the arrangement does not join edges that lie within the
     * tolerance of each other. Once it does, the plane is cut as it stands and this turn goes.
     */
    private fun throughCorner(flat: Plane): Plane? {
        val own = face.surface
        val near = body.vertices.map { it.position }.filter {
            abs(flat.signedDistance(it)) <= tolerance.linear && abs(own.signedDistance(it)) > tolerance.linear
        }
        val corner = near.maxByOrNull { abs(flat.signedDistance(it)) } ?: return null
        val hinge = face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.minBy { abs(flat.signedDistance(it)) }
        val along = face.normalAt(hinge) cross flat.frame.z
        val normal = (along cross (corner - hinge)).takeIf { it.length > tolerance.linear * tolerance.linear }?.normalized() ?: return null
        return Plane(Frame.fromZ(hinge, if ((normal dot flat.frame.z) < 0.0) -normal else normal))
    }

    /**
     * [body] cut along [target], the cone a round face is drafted to where that cuts into the body, as far as the faces
     * beside it close the cut off, where that takes another amount than [made], the same draft made another way, took:
     * there the cone runs on past a face [made] stopped it at, or keeps to the face where [made] cut round past it.
     * Null where it takes the same, or no such cut is made.
     */
    fun deeper(made: Body, target: Surface, targetForward: Boolean): Body? {
        val cone = (target as? Cone)?.takeIf { face.surface is Cone || face.surface is Cylinder } ?: return null
        if (!holdsFace(cone, targetForward)) return null
        val limits = face.edges.map { edge -> limitAt(edge, true) ?: return null }.filterIsInstance<Limit.At>()
        val cut =
            cutWithin(listOf(Limit.At(cone, targetForward)) + limits) { lumps -> lumps.all { besideFace(it, cone.frame) } } ?: return null
        val other = abs(MassProperties.of(made).volume - MassProperties.of(cut).volume)
        return cut.takeIf { other > tolerance.linear * margin * margin && BodyCheck.wholeSince(it, listOf(body), tolerance) }
    }

    /** Whether [lump] keeps to the part of the turn about [axis] the face spans: a cut that runs on round it is no cut of this face. */
    private fun besideFace(lump: Body, axis: Frame): Boolean {
        fun ways(edges: List<Edge>) =
            edges.flatMap { listOf(it.startVertex.position, it.midpoint, it.endVertex.position) }.mapNotNull { at ->
                val from = at - axis.origin
                (from - axis.z * (from dot axis.z)).takeIf { it.length > tolerance.linear }?.normalized()
            }
        val spanned = ways(face.edges)
        val middle = spanned.fold(Vec3.ZERO) { sum, way -> sum + way }.takeIf { it.length > SMOOTH_NORMALS }?.normalized() ?: return true
        val least = spanned.minOf { it dot middle }
        return ways(lump.edges).all { (it dot middle) >= least - SMOOTH_NORMALS }
    }

    /** Where the piece stops past an edge of the face. */
    private sealed interface Limit {
        /** Nowhere: it runs on until it comes out of the body, or meets it. */
        data object None : Limit

        /** At [surface], on the side its normal points to, or away from it where not [forward]. */
        class At(val surface: Surface, val forward: Boolean) : Limit
    }

    /** Where a piece cut away, or added where not [cuts], stops at [edge], or null where no surface says. */
    private fun limitAt(edge: Edge, cuts: Boolean): Limit? {
        val beside = body.facesOn(edge).firstOrNull { it !== face }
        if (beside == null || within == null) return null
        val normal = beside.normalAt(edge.midpoint)
        val rises = ((within - edge.midpoint) dot normal) > tolerance.linear
        return when {
            runsOver(edge, beside) -> wallOver(edge)?.let { Limit.At(it, true) }
            rises != cuts -> Limit.None
            else -> Limit.At(beside.surface, beside.forward == cuts).takeIf { holdsFace(it.surface, it.forward) }
        }
    }

    /**
     * Whether the face runs smoothly over [edge] into [beside]. A round ends in a corner the file writes as a B-spline,
     * smooth no nearer than it is fitted; a flat face's plane runs on past such a corner as past any edge.
     */
    private fun runsOver(edge: Edge, beside: Face): Boolean {
        val (own, other) = face.normalAt(edge.midpoint) to beside.normalAt(edge.midpoint)
        return other.distanceTo(own) <= SMOOTH_NORMALS ||
            (face.surface !is Plane && (own dot other) > 0.0 && smoothAlong(edge, face, beside, tolerance))
    }

    /** [body] less what of it, about the face, lies within every one of [limits]; null where nothing does, or its lumps are not [wanted]. */
    private fun cutWithin(limits: List<Limit.At>, wanted: (List<Body>) -> Boolean = { true }): Body? {
        val taken = roomWithin(limits)?.let { Booleans.intersect(body, it, tolerance).orNull() }?.takeIf { it.faces.isNotEmpty() }
        return lumpsOf(taken ?: return null)?.takeIf(wanted)?.fold(body as Body?) { left, lump ->
            left?.let { Booleans.subtract(it, lump, tolerance).orNull() }
        }
    }

    /**
     * The room every one of [limits] leaves about the body. Closed off before it meets the body, so no limit is held
     * against what the body has elsewhere, past the others.
     */
    private fun roomWithin(limits: List<Limit.At>): Body? =
        limits.fold(boxOf(grown(body.bounds, margin))) { left, limit -> left?.within(limit) }

    private fun boxOf(about: Aabb): Body? {
        val size = about.size
        return Solids.extrude(Profile.rectangle(size.x, size.y), Frame(about.min, Vec3.X, Vec3.Y), size.z, name, tolerance).orNull()
    }

    /** [body] with what lies open before the face, within every one of [limits], added to it; null where nothing does. */
    private fun filledWithin(limits: List<Limit.At>): Body? {
        val about = grown(body.bounds, margin) to margin
        val before = when (val own = face.surface) {
            is Plane -> halfSpaceBox(own, face.forward, about, name, tolerance)
            else -> limits.firstNotNullOfOrNull { limit ->
                (limit.surface as? Plane)?.let { halfSpaceBox(it, limit.forward, about, name, tolerance) }
            }?.within(Limit.At(own, face.forward))
        }
        val room = limits.fold(before) { left, limit -> left?.within(limit) } ?: return null
        val open = Booleans.subtract(room, body, tolerance).orNull() ?: return null
        // A piece no face closes off runs out to the edge of the room it was cut from: the plane meets the body nowhere there.
        val inside = about.first
        val lumps = lumpsOf(open)?.takeIf { lumps -> lumps.all { inside.holds(it.bounds) } }
        return lumps?.fold(body as Body?) { left, lump -> left?.let { Booleans.union(it, lump, tolerance).orNull() } }
    }

    private fun Aabb.holds(other: Aabb): Boolean = listOf(other.min - min, max - other.max).all { minOf(it.x, it.y, it.z) >= 0.0 }

    private fun lumpsOf(piece: Body): List<Body>? {
        whileWanted(::wantedStill)
        return lumpsOn(piece, listOf(face), tolerance).takeIf { it.isNotEmpty() }
    }

    /** Whether [made] has a wall swept from an edge of the face that carries on no neighbour of the face. */
    private fun leavesWalls(made: Body): Boolean {
        val beside = face.edges.flatMap(body::facesOn).distinct().filter { it !== face }
        return made.faces.filter { it.name.value.startsWith("${face.name.value}.prism.") }.any { wall ->
            val at = wall.edges.first().midpoint
            beside.none { it.surface.coincidesWith(wall.surface, tolerance, at) && (it.normalAt(at) dot wall.normalAt(at)) > 0.0 }
        }
    }

    /** Whether no edge of the face reaches behind [surface], the side away from its normal, turned about where not [forward]. */
    private fun holdsFace(surface: Surface, forward: Boolean): Boolean = face.edges.all { edge ->
        listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position).all {
            surface.signedDistance(it) * (if (forward) 1.0 else -1.0) >= -tolerance.linear
        }
    }

    /** The plane through the straight [edge] square to the face, its normal to the face's own side of it. */
    private fun wallOver(edge: Edge): Plane? {
        if (within == null || edge.curve !is Line) return null
        val outThere = face.normalAt(edge.midpoint)
        val across = ((edge.endVertex.position - edge.startVertex.position) cross outThere).normalized()
        val inward = if (((within - edge.midpoint) dot across) > 0.0) across else -across
        return Plane(Frame.fromZ(edge.midpoint, inward, outThere))
    }

    private val name = "${face.name.value}.draft"

    /** What of this body lies on [limit]'s side of its surface; null where nothing does, or that surface bounds no solid here. */
    private fun Body.within(limit: Limit.At): Body? {
        whileWanted(::wantedStill)
        val fit = this@DraftThrough.tolerance
        val about = grown(this@DraftThrough.body.bounds, margin)
        val surface = limit.surface
        val left = if (surface is Plane) {
            halfSpaceBox(surface, limit.forward, about to margin, name, fit)?.let { Booleans.intersect(this, it, fit) }
        } else {
            solidIn(surface, about)?.let { if (limit.forward) Booleans.subtract(this, it, fit) else Booleans.intersect(this, it, fit) }
        }
        return left?.orNull()?.takeIf { it.faces.isNotEmpty() }
    }

    /** The solid a cylinder or a cone holds, as far as [about] reaches. */
    private fun solidIn(surface: Surface, about: Aabb): Body? = when (surface) {
        is Cylinder -> coneSolid(Cone(surface.frame, surface.radius, 0.0), about, margin, name, tolerance)
        is Cone -> coneSolid(surface, about, margin, name, tolerance)
        else -> null
    }
}
