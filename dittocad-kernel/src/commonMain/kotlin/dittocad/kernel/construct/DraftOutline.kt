package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.wantedStill
import dittocad.kernel.diagnostics.whileWanted
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate

/**
 * A flat face drafted to a plane where the surfaces beside it, carried on whole, do not close the piece off between
 * them: its outline turns inward as well as outward, or the plane crosses it, so part is cut away and part filled in.
 * Each edge still gives the side of the face beside it, carried on, that the piece keeps to, or none where the body
 * itself ends the piece there. Those sides are put together as the outline itself is ([OutlineFormula]): both where it
 * turns outward, either where it turns inward, and a hole in the face the other way about.
 */
internal class DraftOutline(private val body: Body, private val face: Face, private val tolerance: Tolerance) {
    private val own = face.surface as Plane
    private val out = face.normalAt(face.edges.first().midpoint)
    private val across = out cross own.frame.x
    private val margin = face.bounds.size.length
    private val about = grown(body.bounds, margin)
    private val name = "${face.name.value}.draft"

    /** Where a piece may lie: anywhere, nowhere, or within a solid. */
    private sealed interface Region {
        data object Anywhere : Region

        data object Nowhere : Region

        class Within(val solid: Body) : Region
    }

    /** No region is made: a surface that bounds no solid here, or a solid operation that fails. */
    private class NotMade : RuntimeException()

    private fun notMade(): Nothing = throw NotMade()

    /** [body] cut and filled along [flat], the plane the face is drafted to, the body behind it where [forward]; null where it is not made. */
    fun across(flat: Plane, forward: Boolean): Body? = try {
        if (!face.loops.all { loop -> loop.coedges.all(::carriedOn) && roundsApart(loop) }) throw NotMade()
        val way = if (forward) 1.0 else -1.0
        val marks = face.edges.flatMap { listOf(it.startVertex.position, it.midpoint) } + face.interiorPoints()
        val before = marks.filter { flat.signedDistance(it) * way > tolerance.linear }
        val behind = marks.filter { flat.signedDistance(it) * way < -tolerance.linear }
        val cut = if (before.isEmpty()) body else cutAway(flat, forward, before)
        val made = if (behind.isEmpty() || cut == null) cut else filledIn(cut, flat, forward, behind)
        made?.takeIf { it !== body && BodyCheck.findingsSince(it, listOf(body), tolerance).isEmpty() }
    } catch (_: NotMade) {
        null
    }

    private fun cutAway(flat: Plane, forward: Boolean, at: List<Vec3>): Body? {
        val beyond = body.within(flat, forward)?.within(own, !face.forward) ?: return null
        val piece = beyond.within(region) ?: return null
        val lumps = lumpsAt(piece, at) ?: return null
        return lumps.fold(body as Body?) { left, lump -> left?.let { Booleans.subtract(it, lump, tolerance).orNull() } }
    }

    private fun filledIn(onto: Body, flat: Plane, forward: Boolean, at: List<Vec3>): Body? {
        val room = half(own, face.forward).within(flat, !forward)?.within(region) ?: return null
        val open = Booleans.subtract(room, body, tolerance).orNull()?.takeIf { it.faces.isNotEmpty() } ?: return null
        // A piece that runs out to the edge of the room met the body nowhere: the plane runs off it there.
        val lumps = lumpsAt(open, at)?.takeIf { lumps -> lumps.all { about.holds(it.bounds) } } ?: return null
        return lumps.fold(onto as Body?) { left, lump -> left?.let { Booleans.union(it, lump, tolerance).orNull() } }
    }

    /** The lumps of [piece] that reach any of [at], points of the face; null where none does. */
    private fun lumpsAt(piece: Body, at: List<Vec3>): List<Body>? {
        whileWanted(::wantedStill)
        return piece.shells.map(::Body).filter { lump ->
            at.any { lump.locate(it, tolerance) != Containment.OUTSIDE }
        }.takeIf { it.isNotEmpty() }
    }

    /** Where a piece may lie: within every loop's region. */
    private val region: Region by lazy {
        val all = paired(face.loops.map(::regionOf), ::both)
        if (all is Region.Within && face.interiorPoints().any { all.solid.locate(it, tolerance) == Containment.OUTSIDE }) throw NotMade()
        all
    }

    private fun regionOf(loop: Loop): Region {
        val points = ArrayList<Vec2>()
        val edgeOf = ArrayList<Int>()
        loop.coedges.forEachIndexed { index, use ->
            val (from, to) = if (use.forward) use.edge.start to use.edge.end else use.edge.end to use.edge.start
            // A straight edge is one stretch; a curved one is two, through its middle.
            val at = if (use.edge.curve is Line) listOf(from) else listOf(from, (from + to) / 2)
            at.forEach {
                points += flat(use.edge.curve.point(it))
                edgeOf += index
            }
        }
        val sides = loop.coedges.map(::sideOf)
        // Walked with the face on its left, a hole runs the other way about: its formula is that of the hole, turned.
        val area = points.indices.sumOf { points[it] cross points[(it + 1) % points.size] }
        val formula = if (area > 0.0) {
            OutlineFormula.of(points, edgeOf)
        } else {
            OutlineFormula.of(points.reversed(), edgeOf.reversed().let { it.drop(1) + it.first() }).turned()
        }
        return regionOf(formula, sides)
    }

    private fun regionOf(formula: OutlineFormula, sides: List<Region>): Region = when (formula) {
        is OutlineFormula.Side -> sides[formula.edge]
        is OutlineFormula.All -> paired(formula.parts.map { regionOf(it, sides) }, ::both)
        is OutlineFormula.Any -> paired(formula.parts.map { regionOf(it, sides) }, ::either)
    }

    /** [regions] joined two and two, then those two and two: each solid is met by one about its own size. */
    private fun paired(regions: List<Region>, join: (Region, Region) -> Region): Region =
        if (regions.size == 1) regions.single() else paired(regions.chunked(2) { it.reduce(join) }, join)

    private fun both(a: Region, b: Region): Region = when {
        a is Region.Nowhere || b is Region.Nowhere -> Region.Nowhere
        a is Region.Within && b is Region.Within && a.solid === b.solid -> a
        a is Region.Within && b is Region.Within -> solidOr(Booleans.intersect(a.solid, b.solid, tolerance).orNull())
        a is Region.Within -> a
        else -> b
    }

    private fun either(a: Region, b: Region): Region = when {
        a is Region.Anywhere || b is Region.Anywhere -> Region.Anywhere
        a is Region.Within && b is Region.Within && a.solid === b.solid -> a
        a is Region.Within && b is Region.Within -> solidOr(Booleans.union(a.solid, b.solid, tolerance).orNull())
        a is Region.Within -> a
        else -> b
    }

    private fun solidOr(made: Body?): Region {
        whileWanted(::wantedStill)
        return when {
            made == null -> throw NotMade()
            made.faces.isEmpty() -> Region.Nowhere
            else -> Region.Within(made)
        }
    }

    /**
     * The side of the face beside [use]'s edge the piece keeps to, that face's surface carried on: before a face that
     * rises from this one, behind one that falls away from it. A face this one runs smoothly into stays as it is, so
     * the piece stops at a wall square to this face over the edge.
     */
    private fun sideOf(use: Coedge): Region {
        val edge = use.edge
        val beside = body.facesOn(edge).firstOrNull { it !== face } ?: notMade()
        val middle = (edge.start + edge.end) / 2
        val at = edge.curve.point(middle)
        val along = edge.curve.derivative(middle).normalized() * (if (use.forward) 1.0 else -1.0)
        // Walked with the face on its left, into the face is to the left.
        val inward = out cross along
        val normal = beside.normalAt(at)
        if (normal.distanceTo(out) <= SMOOTH_NORMALS) {
            if (edge.curve !is Line) notMade()
            return Region.Within(half(Plane(Frame.fromZ(at, inward, out)), true))
        }
        val rises = (normal dot inward) > 0.0
        val forward = beside.forward == rises
        return when (val surface = beside.surface) {
            is Plane -> flatSides.getOrPut(surface to forward) { Region.Within(half(surface, forward)) }
            // A round face is carried on only from an arc about its own axis: cut on a slant, its edge is no such arc.
            is Cylinder -> if (edge.curve is Circle) round(Cone(surface.frame, surface.radius, 0.0), forward, use) else notMade()
            is Cone -> if (edge.curve is Circle) round(surface, forward, use) else notMade()
            else -> notMade()
        }
    }

    /** Whether the face beside [use]'s edge is one [sideOf] carries on, asked before any solid is built. */
    private fun carriedOn(use: Coedge): Boolean {
        val edge = use.edge
        val beside = body.facesOn(edge).firstOrNull { it !== face } ?: return false
        val smooth = beside.normalAt(edge.curve.point((edge.start + edge.end) / 2)).distanceTo(out) <= SMOOTH_NORMALS
        return when {
            smooth -> edge.curve is Line
            beside.surface is Plane -> true
            else -> (beside.surface is Cylinder || beside.surface is Cone) && edge.curve is Circle
        }
    }

    /**
     * Whether no two round faces beside [loop] run smoothly into each other. Carried on, two such touch along a line
     * and cross nowhere, and solids that end on both are not yet joined there.
     */
    private fun roundsApart(loop: Loop): Boolean {
        val round = { use: Coedge -> body.facesOn(use.edge).any { it !== face && it.surface !is Plane } }
        val way = { use: Coedge, atEnd: Boolean ->
            val edge = use.edge
            edge.curve.derivative(if (atEnd == use.forward) edge.end else edge.start).normalized() * (if (use.forward) 1.0 else -1.0)
        }
        return loop.coedges.size == 1 || (loop.coedges + loop.coedges.first()).zipWithNext().none { (before, after) ->
            round(before) && round(after) && (way(before, true) cross way(after, false)).length <= SMOOTH_NORMALS
        }
    }

    private val flatSides = LinkedHashMap<Pair<Plane, Boolean>, Region>()

    private val roundSolids = LinkedHashMap<Cone, Body>()

    /**
     * Outside [cone] where [forward], inside it where not, as far as the arc of it that is [use]'s edge bounds the
     * face: an arc that bulges out of the face bounds it only beyond its chord, one that bites into it only before.
     */
    private fun round(cone: Cone, forward: Boolean, use: Coedge): Region {
        val inside = roundSolids.getOrPut(cone) { coneSolid(cone, about, margin(), name, tolerance) ?: throw NotMade() }
        val (from, to) = use.edge.startVertex.position to use.edge.endVertex.position
        val chord = (to - from).takeIf { it.length > tolerance.linear }?.let { it.normalized() * (if (use.forward) 1.0 else -1.0) }
        // The chord's plane lies along the cone's own axis, as the arc's ends do carried on, where that is not along the chord.
        val beforeChord = chord?.let { way ->
            val across = (cone.frame.z cross way).takeIf { it.length > SMOOTH_NORMALS }?.normalized() ?: (out cross way)
            val left = if ((across dot (out cross way)) < 0.0) -across else across
            half(Plane(Frame.fromZ(from, left, way)), true)
        }
        if (!forward) return beforeChord?.let { solidOr(Booleans.union(inside, it, tolerance).orNull()) } ?: Region.Within(inside)
        // All there is about the body, from a plane behind all of it.
        val all = beforeChord ?: half(Plane(Frame.fromZ(own.frame.origin - out * (about.size.length + margin), out)), true)
        return solidOr(Booleans.subtract(all, inside, tolerance).orNull())
    }

    // No two tool solids end on the same far faces: each reaches a little further than the last.
    private var tools = 0

    private fun margin(): Double = margin * (1 + tools++.toDouble() / face.edges.size)

    private fun flat(point: Vec3): Vec2 = (point - own.frame.origin).let { Vec2(it dot own.frame.x, it dot across) }

    private fun half(plane: Plane, forward: Boolean): Body =
        halfSpaceBox(plane, forward, about to margin(), name, tolerance) ?: throw NotMade()

    private fun Aabb.holds(other: Aabb): Boolean = listOf(other.min - min, max - other.max).all { minOf(it.x, it.y, it.z) >= 0.0 }

    private fun Body.within(plane: Plane, forward: Boolean): Body? {
        whileWanted(::wantedStill)
        return Booleans.intersect(this, half(plane, forward), tolerance).orNull()?.takeIf { it.faces.isNotEmpty() }
    }

    private fun Body.within(region: Region): Body? = when (region) {
        is Region.Anywhere -> this
        is Region.Nowhere -> null
        is Region.Within -> Booleans.intersect(this, region.solid, tolerance).orNull()?.takeIf { it.faces.isNotEmpty() }
    }
}
