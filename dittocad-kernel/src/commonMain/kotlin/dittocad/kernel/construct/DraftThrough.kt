package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.wantedStill
import dittocad.kernel.diagnostics.whileWanted
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.anyFaceMeeting
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.edgesWhere
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import kotlin.concurrent.Volatile
import kotlin.math.abs

internal object DraftThroughWork {
    @Volatile
    var skippedLimitClips = 0L
        internal set

    @Volatile
    var deduplicatedLimits = 0L
        internal set
}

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

    /** What [body] gives along [target] without a swept prism or slab, where those would leave synthetic walls. */
    fun withoutWalls(target: Surface, targetForward: Boolean): Body? {
        val flat = target as? Plane ?: return null
        return when (face.surface) {
            is Plane -> along(flat, targetForward)
                ?: throughCorner(flat)?.let { along(it, targetForward) }
                ?: DraftOutline(body, face, tolerance).across(flat, targetForward)
                ?: withoutStrips()?.along(flat, targetForward)
            is Cone, is Cylinder -> along(flat, targetForward)
            else -> null
        }
    }

    /** [body] cut or filled along [target], the face's drafted surface, where [made], the same draft, left such walls, or null. */
    fun instead(made: Body, target: Surface, targetForward: Boolean): Body? {
        val flat = (target as? Plane)?.takeIf { face.surface is Plane } ?: return null
        if (!leavesWalls(made) && !leavesFloor(made, Limit.At(flat, targetForward))) return null
        return along(flat, targetForward)
            ?: throughCorner(flat)?.let { along(it, targetForward) }
            ?: DraftOutline(body, face, tolerance).across(flat, targetForward)
            ?: withoutStrips()?.along(flat, targetForward)
    }

    /**
     * This draft of the body with every strip beside the face taken off: a face that meets nothing but this one and one
     * round face that borders both, as the flat left at the foot of a countersink a wall cuts. The round runs on across
     * it. Null where there is none, or one does not come off.
     */
    private fun withoutStrips(): DraftThrough? {
        val rounds = face.edges.mapNotNull { edge -> body.facesOn(edge).firstOrNull { it !== face } }.distinct()
        val strips = rounds.mapNotNull { strip ->
            strip.edges.flatMap(body::facesOn).distinct().filter { it !== face && it !== strip }.singleOrNull()
                ?.takeIf { it in rounds && !it.forward }?.let { strip to it.surface }
        }
        if (strips.isEmpty()) return null
        val cleared = strips.fold(body as Body?) { left, (strip, round) ->
            val within = solidIn(round, grown(body.bounds, margin))?.let { Booleans.intersect(body, it, tolerance).orNull() }
            val lumps = within?.takeIf { it.faces.isNotEmpty() }?.let { lumpsOn(it, listOf(strip), tolerance) }?.takeIf { it.isNotEmpty() }
            lumps?.fold(left) { rest, lump -> rest?.let { Booleans.subtract(it, lump, tolerance).orNull() } }
        }
        return cleared?.let { it.faceCalled(face.name)?.let { left -> DraftThrough(it, left, tolerance) } }
    }

    /**
     * [body] cut or filled along [target], the plane a round face is drafted to, as far as the faces beside
     * the face close the piece off, where that takes or adds another amount than [made], the same draft made another
     * way; null where it is the same, or no such piece is made.
     */
    private fun flattened(made: Body, target: Surface, targetForward: Boolean): Body? {
        val flat = (target as? Plane)?.takeIf { face.surface is Cone || face.surface is Cylinder } ?: return null
        val through = along(flat, targetForward) ?: return null
        val other = abs(MassProperties.taken(made, through, face.bounds))
        return through.takeIf { other > tolerance.linear * margin * margin }
    }

    private fun along(flat: Plane, targetForward: Boolean): Body? {
        val cuts = holdsFace(flat, targetForward)
        if (!cuts && !holdsFace(flat, !targetForward)) return null
        val drafted = Limit.At(flat, targetForward == cuts)
        return if (cuts) piece(drafted, cuts = true, over = false) { cutWithin(it) } else fill(drafted)
    }

    /** [body] filled within [drafted]. Stopped over a face beside this one it may stand out of the part there: it buries that face instead. */
    private fun fill(drafted: Limit.At): Body? {
        val filled = piece(drafted, cuts = false, over = false) { filledWithin(it) } ?: return null
        val out = face.surface !is Plane && standsOut(filled)
        return if (out) piece(drafted, cuts = false, over = true) { filledWithin(it, box()) } else filled
    }

    /** Whether [filled] reaches past where a face beside this one, rising from it, ends: over the face that falls away there. */
    private fun standsOut(filled: Body): Boolean {
        val at = within ?: return false
        val new = filled.facesSince(body).flatMapTo(LinkedHashSet()) { f ->
            f.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }
        }.filter { p ->
            body.edgesMeeting(Aabb(p, p), tolerance.linear).none { it.startVertex.position == p || it.endVertex.position == p }
        }
        return face.edges.any { edge ->
            val wall = body.facesOn(edge).firstOrNull { it !== face }?.takeIf { runsOver(edge, it) && rises(at, edge, it) }
            wall != null && endsOf(wall, wall.edges).any { end -> new.any { p -> end.inside(p) < -tolerance.linear } }
        }
    }

    /**
     * What [made] makes of the body within [drafted] and where the faces beside the face stop it: [over] those that rise
     * from it, though it runs smoothly into them, it runs on, for they end up buried.
     */
    private fun piece(drafted: Limit.At, cuts: Boolean, over: Boolean, made: (List<Limit.At>) -> Body?): Body? {
        val limits = distinctLimits(face.edges.map { edge -> limitAt(edge, cuts, over) ?: return null }.filterIsInstance<Limit.At>())
        return made(listOf(drafted) + limits)?.takeIf { BodyCheck.wholeSince(it, listOf(body), tolerance) }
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
        val normal = flat.frame.z
        val near = body.edgesWhere { box ->
            val half = (abs(normal.x) * box.size.x + abs(normal.y) * box.size.y + abs(normal.z) * box.size.z) / 2.0
            abs(flat.signedDistance(box.center)) <= half + tolerance.linear
        }.flatMapTo(LinkedHashSet()) { listOf(it.startVertex.position, it.endVertex.position) }.filter {
            abs(flat.signedDistance(it)) <= tolerance.linear && abs(own.signedDistance(it)) > tolerance.linear
        }
        val corner = near.maxByOrNull { abs(flat.signedDistance(it)) } ?: return null
        val hinge = face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.minBy { abs(flat.signedDistance(it)) }
        val along = face.normalAt(hinge) cross normal
        val turned = (along cross (corner - hinge)).takeIf { it.length > tolerance.linear * tolerance.linear }?.normalized() ?: return null
        return Plane(Frame.fromZ(hinge, if ((turned dot normal) < 0.0) -turned else turned))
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
        val limits = distinctLimits(face.edges.map { edge -> limitAt(edge, true) ?: return null }.filterIsInstance<Limit.At>())
        val cut =
            cutWithin(listOf(Limit.At(cone, targetForward)) + limits) { lumps -> lumps.all { besideFace(it, cone.frame) } } ?: return null
        val other = abs(MassProperties.taken(made, cut, face.bounds))
        return cut.takeIf { other > tolerance.linear * margin * margin && BodyCheck.wholeSince(it, listOf(body), tolerance) }
    }

    /**
     * [body] less what of it beside the face lies in [beyond], the solid on the outside of the surface [target] the face
     * is drafted to, as far as the faces beside the face let it. Null where a piece runs out to the sides of [beyond]:
     * it ends on the body's own faces and on [target] alone, or the target closes no cut off.
     */
    fun cutBy(beyond: Body, target: Surface): Body? =
        closedOff(beyond, target, cuts = true) { Booleans.intersect(body, it, tolerance) }?.fold(body as Body?) { left, lump ->
            left?.let { Booleans.subtract(it, lump, tolerance).orNull() }
        }

    /**
     * [body] with what lies open beside the face in [behind], the solid on the inside of the surface [target] the face is
     * drafted to, added to it: the target runs on past the faces beside the face until it meets the body again. Null
     * where the body's own faces and [target] do not close that off.
     */
    fun fillBy(behind: Body, target: Surface): Body? =
        closedOff(behind, target, cuts = false) { Booleans.subtract(it, body, tolerance) }?.fold(body as Body?) { left, lump ->
            left?.let { Booleans.union(it, lump, tolerance).orNull() }
        }?.let(::carriedOn)

    /**
     * The lumps beside the face [taken] makes of the part of [side] its neighbours leave; null where another surface
     * than theirs, the body's or [target] ends one.
     */
    private fun closedOff(side: Body, target: Surface, cuts: Boolean, taken: (Body) -> Outcome<Body>): List<Body>? {
        val rawLimits = face.edges.map { edge -> limitAt(edge, cuts) ?: return null }.filterIsInstance<Limit.At>() +
            face.edges.filter { cuts && it.liesOn(target) }.mapNotNull(::ownSideAt)
        val limits = distinctLimits(rawLimits)
        val local = (listOf(target) + limits.map { it.surface }).toCollection(LinkedHashSet())
        val allBody by lazy { body.faces.mapTo(LinkedHashSet()) { it.surface } }
        return limits.fold(side as Body?) { left, limit -> left?.within(limit) }
            ?.let { taken(it).orNull() }?.takeIf { it.faces.isNotEmpty() }
            ?.let(::lumpsOf)?.takeIf { lumps -> lumps.all { lump -> lump.faces.all { it.liesOnHeld(local) { allBody } } } }
    }

    private fun Face.liesOnHeld(local: Set<Surface>, allBody: () -> Set<Surface>): Boolean = liesOnOneOf(local) ||
        body.anyFaceMeeting(bounds, tolerance.linear) {
            it.surface == surface || edges.take(1).any { edge -> it.surface.coincidesWith(surface, tolerance, edge.midpoint) }
        } ||
        liesOnOneOf(allBody())

    private fun Face.liesOnOneOf(surfaces: Set<Surface>): Boolean =
        surface in surfaces || edges.take(1).any { edge -> surfaces.any { it.coincidesWith(surface, tolerance, edge.midpoint) } }

    private fun Edge.liesOn(surface: Surface): Boolean =
        listOf(startVertex.position, midpoint, endVertex.position).all { abs(surface.signedDistance(it)) <= tolerance.linear }

    /** The side the face lies on of the flat face beside it at [edge], which the draft turns it about: past that one it cuts nothing. */
    private fun ownSideAt(edge: Edge): Limit.At? {
        val beside = body.facesOn(edge).firstOrNull { it !== face }?.surface as? Plane ?: return null
        return within?.let { Limit.At(beside, beside.signedDistance(it) > 0.0) }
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
        class At(val surface: Surface, val forward: Boolean) : Limit {
            /** How far [p] lies on the side it keeps, less than nothing past it. */
            fun inside(p: Vec3): Double = surface.signedDistance(p) * (if (forward) 1.0 else -1.0)
        }
    }

    /** Where a piece cut away, or added where not [cuts], stops at [edge], or null where no surface says. */
    private fun limitAt(edge: Edge, cuts: Boolean, over: Boolean = false): Limit? {
        val beside = body.facesOn(edge).firstOrNull { it !== face }
        if (beside == null || within == null) return null
        val on = if (face.surface is Plane) intoFace(edge) else within
        return when {
            runsOver(edge, beside) && !(over && rises(on, edge, beside)) -> wallOver(edge)?.let { Limit.At(it, true) }
            rises(on, edge, beside) != cuts -> Limit.None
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
    private fun roomWithin(limits: List<Limit.At>): Body? = limits.fold(box()) { left, limit -> left?.within(limit) }

    /** All that lies about the body. */
    private fun box(): Body? {
        val about = grown(body.bounds, margin)
        val size = about.size
        return Solids.extrude(Profile.rectangle(size.x, size.y), Frame(about.min, Vec3.X, Vec3.Y), size.z, name, tolerance).orNull()
    }

    /** [body] with what lies open before the face, within every one of [limits], added to it; null where nothing does. */
    private fun filledWithin(limits: List<Limit.At>, before: Body? = beforeFace(limits)): Body? {
        val room = limits.fold(before) { left, limit -> left?.within(limit) } ?: return null
        val open = Booleans.subtract(room, body, tolerance).orNull() ?: return null
        // A piece no face closes off runs out to the edge of the room it was cut from: the plane meets the body nowhere there.
        val inside = grown(body.bounds, margin)
        val closed = { lumps: List<Body> -> lumps.all { inside.holds(it.bounds) } }
        val lumps = lumpsOf(open)?.let { lumps ->
            overBuried(lumps, closed) ?: if (closed(lumps)) lumps else flushAtMouths(lumps, limits, closed)
        }
        return lumps?.fold(body as Body?) { left, lump -> left?.let { Booleans.union(it, lump, tolerance).orNull() } }?.let(::carriedOn)
    }

    /** [filled] with each face of the body and what the fill carries it on by as one face: two that only meet, a union leaves apart. */
    private fun carriedOn(filled: Body): Body = body.mergeAcrossChanged(filled, tolerance)

    /** What lies open before the face's own surface, about the body: before a round one, within the first flat one of [limits]. */
    private fun beforeFace(limits: List<Limit.At>): Body? {
        val about = grown(body.bounds, margin) to margin
        return when (val own = face.surface) {
            is Plane -> halfSpaceBox(own, face.forward, about, name, tolerance)
            else -> limits.firstNotNullOfOrNull { limit ->
                (limit.surface as? Plane)?.let { halfSpaceBox(it, limit.forward, about, name, tolerance) }
            }?.within(Limit.At(own, face.forward))
        }
    }

    /**
     * What [lumps] leave where they run out over a face rising beside the drafted one, that they bury: as much as ends
     * where that face ended, at the faces that fall away past it, carried on.
     */
    private fun overBuried(lumps: List<Body>, closed: (List<Body>) -> Boolean): List<Body>? {
        val rising = face.edges.mapNotNull { edge ->
            body.facesOn(edge).firstOrNull { it !== face }?.takeIf { rises(within ?: return null, edge, it) }
        }.distinct()
        val ends = rising.flatMap { wall ->
            endsOf(wall, wall.edges.filter { edge -> lumps.any { it.locate(edge.midpoint, tolerance) != Containment.OUTSIDE } })
        }.distinctBy { it.surface }
        if (ends.isEmpty()) return null
        return lumps.flatMap { lump -> ends.fold(lump as Body?) { left, end -> left?.within(end) }?.let(::lumpsOf).orEmpty() }
            .takeIf { it.isNotEmpty() && closed(it) }
    }

    /** Where [wall], a face beside this one, ends at [edges] of it: at the faces that fall away past it there. */
    private fun endsOf(wall: Face, edges: List<Edge>): List<Limit.At> {
        val on = wall.interiorPoints().firstOrNull() ?: return emptyList()
        return edges.mapNotNull { edge ->
            val past = body.facesOn(edge).firstOrNull { it !== wall && it !== face && !it.opens() } ?: return@mapNotNull null
            Limit.At(past.surface, !past.forward).takeIf { !rises(on, edge, past) && holdsFace(it.surface, it.forward) }
        }
    }

    /** Whether the face is the hollow round of a hole: the wall it opens in goes on past it. */
    private fun Face.opens(): Boolean = !forward && surface !is Plane

    /** Whether [beside], the face past [edge] of a face that holds [on], rises from that face there. */
    private fun rises(on: Vec3, edge: Edge, beside: Face): Boolean =
        ((on - edge.midpoint) dot beside.normalAt(edge.midpoint)) > tolerance.linear

    /** A point the size of the face from the middle of [edge], square to it along the flat face, the way the face lies there. */
    private fun intoFace(edge: Edge): Vec3 {
        val at = edge.midpoint
        val use = face.loops.flatMap(Loop::coedges).first { it.edge === edge }
        val runs = edge.curve.derivative((edge.start + edge.end) / 2).normalized() * (if (use.forward) 1.0 else -1.0)
        return at + (face.normalAt(at) cross runs) * margin
    }

    /**
     * What [lumps], filled in within [limits], leave where they run out of the body through a hole the drafted plane
     * cuts lengthwise: as much as ends flush with the first flat face the hole opens on that has it [closed] so.
     */
    private fun flushAtMouths(lumps: List<Body>, limits: List<Limit.At>, closed: (List<Body>) -> Boolean): List<Body>? {
        val flat = limits.first().surface
        val at = within ?: return null
        val beside = face.edges.flatMapTo(LinkedHashSet(), body::facesOn)
        return lumps.flatMap { lump ->
            val flats = body.facesMeeting(lump.bounds, tolerance.linear)
                .filter { it.surface is Plane && it !in beside }
                .sortedBy { abs(it.surface.signedDistance(at)) }
            flats.asSequence().filter { opening -> opening.loops.any { cutLengthwise(it, flat, lump) } }
                .firstNotNullOfOrNull { mouth ->
                    lump.within(Limit.At(mouth.surface, !mouth.forward))?.let(::lumpsOf)
                        ?.takeIf { left -> closed(left) && left.all { stopsAtRim(it, mouth, flat) } }
                } ?: return null
        }
    }

    /** Whether where [lump] ends at [mouth]'s plane it fills the hole there: up to the hole's rim and to [flat], and nowhere else. */
    private fun stopsAtRim(lump: Body, mouth: Face, flat: Surface): Boolean {
        val on = { surface: Surface, at: Vec3 -> abs(surface.signedDistance(at)) <= tolerance.linear }
        val level = { edge: Edge -> listOf(edge.startVertex.position, edge.midpoint).all { on(mouth.surface, it) } }
        val caps = lump.faces.filter { it.surface is Plane && it.edges.all(level) }
        return caps.flatMap { it.edges }.all { edge ->
            on(flat, edge.midpoint) || mouth.edges.any { it.distanceTo(edge.midpoint) <= tolerance.linear }
        }
    }

    /** Whether [flat] crosses [rim] where [lump] reaches it. */
    private fun cutLengthwise(rim: Loop, flat: Surface, lump: Body): Boolean = rim.coedges.map { it.edge }.any { edge ->
        curveSurfaceContact(edge.curve, edge.start, edge.end, flat, tolerance).parameters
            .any { lump.locate(edge.curve.point(it), tolerance) == Containment.BOUNDARY }
    }

    private fun distinctLimits(limits: List<Limit.At>): List<Limit.At> {
        if (limits.size <= 1) return limits
        val unique = ArrayList<Limit.At>(limits.size)
        for (limit in limits) {
            if (unique.any { sameLimit(it, limit) }) {
                DraftThroughWork.deduplicatedLimits++
            } else {
                unique.add(limit)
            }
        }
        return unique
    }

    private fun sameLimit(a: Limit.At, b: Limit.At): Boolean {
        if (a.forward == b.forward && a.surface == b.surface) return true
        val pa = a.surface as? Plane ?: return false
        val pb = b.surface as? Plane ?: return false
        val na = if (a.forward) pa.frame.z else -pa.frame.z
        val nb = if (b.forward) pb.frame.z else -pb.frame.z
        return (na dot nb) > 1.0 - tolerance.angular && abs((pa.frame.origin - pb.frame.origin) dot na) <= tolerance.linear
    }

    private fun Aabb.holds(other: Aabb): Boolean = other.minX >= minX && other.maxX <= maxX && holdsY(other)

    private fun Aabb.holdsY(other: Aabb): Boolean = other.minY >= minY && other.maxY <= maxY && holdsZ(other)

    private fun Aabb.holdsZ(other: Aabb): Boolean = other.minZ >= minZ && other.maxZ <= maxZ

    private fun lumpsOf(piece: Body): List<Body>? {
        whileWanted(::wantedStill)
        return lumpsOn(piece, listOf(face), tolerance).takeIf { it.isNotEmpty() }
    }

    /** Whether [made] has a wall swept from an edge of the face that carries on no neighbour of the face. */
    private fun leavesWalls(made: Body): Boolean {
        val beside = face.edges.flatMap(body::facesOn).distinct().filter { it !== face }
        return made.facesSince(body).filter { it.name.value.startsWith("${face.name.value}.prism.") }.any { wall ->
            val at = wall.edges.first().midpoint
            beside.none { it.surface.coincidesWith(wall.surface, tolerance, at) && (it.normalAt(at) dot wall.normalAt(at)) > 0.0 }
        }
    }

    /** Whether a pocket in the face, of which [taken] goes with a cut, still has a corner standing there in [made]. */
    private fun leavesFloor(made: Body, taken: Limit.At): Boolean {
        val pockets = face.loops.drop(1).flatMap(Loop::coedges).map(Coedge::edge).flatMap { edge ->
            body.facesOn(edge).filter { it !== face && !rises(intoFace(edge), edge, it) }
        }
        val own = face.edges.flatMapTo(LinkedHashSet()) { listOf(it.startVertex.position, it.endVertex.position) }
        val corners = pockets.distinct().flatMap { wall -> wall.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) } }
            .filterTo(LinkedHashSet()) { it !in own && taken.inside(it) > tolerance.linear }
        return corners.any { p ->
            made.edgesMeeting(Aabb(p, p), tolerance.linear).any { it.startVertex.position == p || it.endVertex.position == p }
        }
    }

    /** Whether no edge of the face reaches behind [surface], the side away from its normal, turned about where not [forward]. */
    private fun holdsFace(surface: Surface, forward: Boolean): Boolean = face.edges.all { edge ->
        val turns = (surface as? Plane)?.let { edge.extremes(it.frame.z).map(edge.curve::point) }.orEmpty()
        (turns + edge.startVertex.position + edge.midpoint + edge.endVertex.position).all {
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

    private val name = draftToolName(face)

    /** What of this body lies on [limit]'s side of its surface; null where nothing does, or that surface bounds no solid here. */
    private fun Body.within(limit: Limit.At): Body? {
        whileWanted(::wantedStill)
        val fit = this@DraftThrough.tolerance
        val surface = limit.surface
        if (surface is Plane) {
            if (boxMinSigned(bounds, surface, limit.forward) > fit.linear) {
                DraftThroughWork.skippedLimitClips++
                return this
            }
            if (boxMaxSigned(bounds, surface, limit.forward) < -fit.linear) {
                DraftThroughWork.skippedLimitClips++
                return null
            }
        }
        val about = grown(this@DraftThrough.body.bounds, margin)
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

internal fun Body.mergeAcrossChanged(made: Body, tolerance: Tolerance): Body {
    val changed = made.facesSince(this)
    if (changed.isEmpty()) return made
    val touched = changed + changed.flatMap { it.edges }.flatMap(made::facesOn)
    val names = touched.flatMap { it.origins }.filterTo(LinkedHashSet()) { faceCalled(it) != null }
    if (names.isEmpty()) return made
    return Body(Simplifier(tolerance, names, across = { a, b -> !holds(a) || !holds(b) }).run(made.faces))
}
