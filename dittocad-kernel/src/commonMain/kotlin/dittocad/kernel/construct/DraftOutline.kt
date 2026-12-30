package dittocad.kernel.construct

import dittocad.kernel.KeptAmong
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.diagnostics.wantedStill
import dittocad.kernel.diagnostics.whileWanted
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.BesideWatch
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.keptOrCarried
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.noteBesideHeld
import dittocad.kernel.topology.watchingBeside
import kotlin.math.PI
import kotlin.math.abs

/**
 * A flat face drafted to a plane where the surfaces beside it, carried on whole, do not close the piece off between
 * them: its outline turns inward as well as outward, or the plane crosses it, so part is cut away and part filled in.
 * Each edge still gives the side of the face beside it, carried on, that the piece keeps to, or none where the body
 * itself ends the piece there. Those sides are put together as the outline itself is ([OutlineFormula]): both where it
 * turns outward, either where it turns inward, and a hole in the face the other way about.
 */
internal class DraftOutline(
    private val body: Body,
    private val face: Face,
    private val tolerance: Tolerance,
    private val near: Boolean = false,
    private val builtRegion: () -> Unit = {},
) {
    private val own = face.surface as Plane
    private val out = face.normalAt(face.edges.first().midpoint)
    private val across = out cross own.frame.x
    private val interior by lazy { face.interiorPoints() }

    // How far the tool solids reach past the face, and the box they fill: set by the plane the face is drafted to.
    private var margin = 0.0
    private var about = face.bounds
    private val name = draftToolName(face)

    /** Where a piece may lie: anywhere, nowhere, or within a solid. */
    private sealed interface Region {
        data object Anywhere : Region

        data object Nowhere : Region

        class Within(val solid: Body) : Region
    }

    /** No region is made: a surface that bounds no solid here, or a solid operation that fails. */
    private class NotMade : RuntimeException()

    private fun notMade(): Nothing = throw NotMade()

    /**
     * [body] cut and filled along [flat], the plane the face is drafted to, the body behind it where [forward]; null
     * where it is not made. The tool solids reach about the whole body; where those do not close the piece, ones that
     * stand no higher than the change itself are tried.
     */
    fun across(flat: Plane, forward: Boolean): Body? = made(flat, forward) ?: if (near) {
        null
    } else {
        DraftOutline(body, face, tolerance, near = true, builtRegion = builtRegion).made(flat, forward)
    }

    private fun made(flat: Plane, forward: Boolean): Body? = try {
        stillWanted()
        tools = 0
        cutFirst = null
        flatSides.clear()
        roundSolids.clear()
        if (!face.loops.all { loop -> loop.coedges.all(::carriedOn) }) throw NotMade()
        val way = if (forward) 1.0 else -1.0
        val marks = interior + face.edges.flatMap { edge ->
            edge.extremes(flat.frame.z).map(edge.curve::point) + edge.startVertex.position + edge.midpoint
        }
        val reach = marks.maxOf { abs(flat.signedDistance(it)) }
        // A piece stands no higher than the planes stand apart over the face, taken as far about the face as that height.
        margin = if (near) {
            val box = grown(face.bounds, reach)
            maxOf(abs(boxMinSigned(box, flat, true)), abs(boxMaxSigned(box, flat, true)))
        } else {
            face.bounds.size.length
        }
        if (margin <= tolerance.linear) throw NotMade()
        about = grown(if (near) face.bounds else body.bounds, margin)
        val before = marks.filter { flat.signedDistance(it) * way > tolerance.linear }
        val behind = marks.filter { flat.signedDistance(it) * way < -tolerance.linear }
        val cut = if (before.isEmpty()) body else cutAway(flat, forward, before)
        val made = if (behind.isEmpty() || cut == null) cut else filledIn(cut, flat, forward, behind)
        made?.takeIf { it !== body && BodyCheck.wholeSince(it, listOf(body), tolerance) }
    } catch (_: NotMade) {
        null
    }

    private fun cutAway(flat: Plane, forward: Boolean, at: List<Vec3>): Body? {
        val wedge = half(flat, forward).within(own, !face.forward) ?: return null
        val room = wedge.within(region(cutting = true)) ?: return null
        val piece = Booleans.intersect(body, room, tolerance).orNull()?.takeIf { it.faces.isNotEmpty() } ?: return null
        // A piece that runs out to the edge of the tool solids was cut short by them.
        val lumps = lumpsAt(piece, at)?.takeIf { lumps -> lumps.all { about.holds(it.bounds) } } ?: return null
        return lumps.fold(body as Body?) { left, lump -> left?.let { Booleans.subtract(it, lump, tolerance).orNull() } }
    }

    private fun filledIn(onto: Body, flat: Plane, forward: Boolean, at: List<Vec3>): Body? {
        val room = half(own, face.forward).within(flat, !forward)?.within(region(cutting = false)) ?: return null
        val open = Booleans.subtract(room, body, tolerance).orNull()?.takeIf { it.faces.isNotEmpty() } ?: return null
        // A piece that runs out to the edge of the room met the body nowhere: the plane runs off it there.
        val lumps = lumpsAt(open, at)?.takeIf { lumps -> lumps.all { about.holds(it.bounds) } } ?: return null
        return lumps.fold(onto as Body?) { left, lump -> left?.let { Booleans.union(it, lump, tolerance).orNull() } }
    }

    /** The lumps of [piece] that reach any of [at], points of the face; null where none does. */
    private fun lumpsAt(piece: Body, at: List<Vec3>): List<Body>? {
        whileWanted(::wantedStill)
        return piece.shells.map(::Body).filter { lump ->
            val box = lump.bounds
            at.any { box.contains(it, tolerance.linear) && lump.locate(it, tolerance) != Containment.OUTSIDE }
        }.takeIf { it.isNotEmpty() }
    }

    private data class Outline(val face: Face, val near: Boolean)

    private data class Reach(val tolerance: Tolerance, val box: Aabb, val margin: Double, val firstTool: Int)

    private class Regions(val pockets: Set<Loop>) {
        val cut = KeptAmong<Built>()
        val fill = KeptAmong<Built>()
    }

    private class Sides(val planes: Map<Pair<Plane, Boolean>, Region>, val rounds: Map<Surface, Body>)

    private class Built(val region: Region?, val nextTool: Int, val held: Double, val sides: Sides?)

    private val regions by lazy {
        body.keptOrCarried(Outline(face, near)) {
            // A pocket holds back the fill but the cut takes what stands under it.
            val pockets = face.loops.drop(1).filter { it.coedges.none(::rises) }.toSet()
            Regions(pockets) to (body.facesBeside(face) + face)
        }
    }

    private var cutFirst: Built? = null

    private fun region(cutting: Boolean): Region {
        stillWanted()
        val cut = cutFirst
        if (!cutting && cut != null && cut.sides == null) return cut.region ?: notMade()
        val pockets = if (cutting) regions.pockets else emptySet()
        val cache = if (pockets.isEmpty()) regions.fill else regions.cut
        val built = cache.of(Reach(tolerance, about, margin, tools)) { buildRegion(pockets) }
        noteBesideHeld(tolerance, built.held)
        tools = built.nextTool
        if (cutting) cutFirst = built
        return built.region ?: notMade()
    }

    private fun buildRegion(pockets: Set<Loop>): Built {
        // The fill after a cut shares its tools, whose sizes depend on the order they were made.
        cutFirst?.sides?.let {
            flatSides.putAll(it.planes)
            roundSolids.putAll(it.rounds)
        }
        val watch = BesideWatch()
        val result = try {
            watchingBeside(watch) { within(if (pockets.isEmpty()) face.loops else face.loops - pockets) }
        } catch (_: NotMade) {
            null
        }
        builtRegion()
        stillWanted()
        val sides = if (pockets.isEmpty()) null else Sides(flatSides.toMap(), roundSolids.toMap())
        return Built(result, tools, watch.maxHeld, sides)
    }

    private fun within(loops: List<Loop>): Region {
        // Each loop's rounds are put on and taken off within that loop: a round of the outer edge covers no hole again.
        val all = paired(loops.map { loop -> listOf(bulges, bites).forEach { it.clear() }.let { rounded(regionOf(loop)) } }, ::both)
        if (all is Region.Within && interior.any { all.solid.locate(it, tolerance) == Containment.OUTSIDE }) throw NotMade()
        return all
    }

    /** Whether the face beside [use]'s edge rises from this one, or runs smoothly on from it. */
    private fun rises(use: Coedge): Boolean {
        val edge = use.edge
        val beside = body.facesOn(edge).firstOrNull { it !== face } ?: notMade()
        val normal = beside.normalAt(edge.midpoint)
        return normal.distanceTo(out) <= SMOOTH_NORMALS || (normal dot inward(use)) > 0.0
    }

    /** The way into the face from the middle of [use]'s edge: walked with the face on its left, to the left. */
    private fun inward(use: Coedge): Vec3 =
        out cross (use.edge.curve.derivative((use.edge.start + use.edge.end) / 2).normalized() * (if (use.forward) 1.0 else -1.0))

    private fun regionOf(loop: Loop): Region {
        val points = ArrayList<Vec2>()
        val edgeOf = ArrayList<Int>()
        loop.coedges.forEachIndexed { index, use ->
            val from = if (use.forward) use.edge.start else use.edge.end
            // Each edge is one stretch: an arc counts as its chord, what lies between the two put on or taken off after.
            points += flat(use.edge.curve.point(from))
            edgeOf += index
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
        a is Region.Within && b is Region.Within && !a.solid.bounds.overlaps(b.solid.bounds, tolerance.linear) -> Region.Nowhere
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
        val at = edge.midpoint
        val inward = inward(use)
        val normal = beside.normalAt(at)
        if (normal.distanceTo(out) <= SMOOTH_NORMALS) {
            if (edge.curve !is Line) notMade()
            return Region.Within(half(Plane(Frame.fromZ(at, inward, out)), true))
        }
        val rises = (normal dot inward) > 0.0
        val forward = beside.forward == rises
        return when (val surface = beside.surface) {
            is Plane -> flatSides.getOrPut(surface to forward) { Region.Within(half(surface, forward)) }
            // A round face is carried on from an arc about its own axis or from a line of its own: cut on a slant, its edge is neither.
            is Cylinder -> round(Round(surface, edge.curve is Line) { surface.frame.z }, forward, use)
            is Cone -> round(
                Round(surface, edge.curve is Line) {
                    surface.frame.origin - surface.frame.z * (surface.radius / surface.slope) -
                        it
                },
                forward,
                use,
            )
            is Sphere -> round(Round(surface, false) { out }, forward, use)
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
            beside.surface is Cylinder || beside.surface is Cone -> edge.curve is Circle || edge.curve is Line
            else -> beside.surface is Sphere && edge.curve is Circle
        }
    }

    private val flatSides = LinkedHashMap<Pair<Plane, Boolean>, Region>()

    private val roundSolids = LinkedHashMap<Surface, Body>()

    /**
     * A round face beside the face: its [surface], [whole] where the face meets it along one of its own lines, so that
     * all of it bounds the piece, and [along], the way from a point of an arc's end that the chord's plane runs: along
     * a cylinder's axis, towards a cone's apex, square to the face for a sphere.
     */
    private class Round(val surface: Surface, val whole: Boolean, val along: (Vec3) -> Vec3)

    /**
     * The side of the round face [beside], carried on from [use]'s edge, the piece keeps to: outside it where
     * [forward], inside it where not. An arc with two ends counts as its chord, the plane through those ends that runs
     * as the round's own lines do, and what of the round lies beyond the chord is put on ([bulges]), or what lies
     * before it taken off ([bites]), once the chords have closed the piece: two rounds that run smoothly into each
     * other then meet only along the line both chords end on.
     */
    private fun round(beside: Round, forward: Boolean, use: Coedge): Region {
        val inside = roundSolids.getOrPut(beside.surface) { solidIn(beside.surface) ?: throw NotMade() }
        val (from, to) = use.edge.startVertex.position to use.edge.endVertex.position
        val way = (to - from).takeIf { !beside.whole && it.length > tolerance.linear }?.let {
            it.normalized() *
                (if (use.forward) 1.0 else -1.0)
        }
        if (way == null) {
            // A whole round has no chord: all there is about the body, from a plane behind all of it, less the round.
            val all = half(Plane(Frame.fromZ(own.frame.origin - out * (about.size.length + margin), out)), true)
            return if (forward) solidOr(Booleans.subtract(all, inside, tolerance).orNull()) else Region.Within(inside)
        }
        val across = (beside.along(from) cross way).takeIf { it.length > SMOOTH_NORMALS }?.normalized() ?: (out cross way)
        val chord = Plane(Frame.fromZ(from, if ((across dot (out cross way)) < 0.0) -across else across, way))
        val between = when {
            boxMaxSigned(inside.bounds, chord, forward) < -tolerance.linear -> null
            boxMinSigned(inside.bounds, chord, forward) > tolerance.linear -> inside
            else -> Booleans.intersect(inside, half(chord, forward), tolerance).orNull()?.takeIf { it.faces.isNotEmpty() }
        }
        if (between != null) (if (forward) bites else bulges) += between
        return Region.Within(half(chord, true))
    }

    /** The solid [surface] holds, as far as the body reaches. */
    private fun solidIn(surface: Surface): Body? = when (surface) {
        is Cylinder -> coneSolid(Cone(surface.frame, surface.radius, 0.0), about, margin(), name, tolerance)
        is Cone -> coneSolid(surface, about, margin(), name, tolerance)
        is Sphere -> {
            val (low, high) = Vec2(0.0, -surface.radius) to Vec2(0.0, surface.radius)
            val half = ProfileLoop.Path(low, listOf(Segment.ArcTo(high, Vec2(0.0, 0.0), true), Segment.LineTo(low)))
            val frame = Frame(surface.frame.origin, surface.frame.x, surface.frame.z)
            Solids.revolve(Profile(half), frame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2.0 * PI, name, tolerance).orNull()
        }
        else -> null
    }

    private val bulges = ArrayList<Body>()

    private val bites = ArrayList<Body>()

    /** [region] with the [bulges] put on and the [bites] taken off. */
    private fun rounded(region: Region): Region {
        val full = bulges.fold(region) { all, bulge ->
            when (all) {
                is Region.Anywhere -> all
                is Region.Nowhere -> Region.Within(bulge)
                is Region.Within -> solidOr(Booleans.union(all.solid, bulge, tolerance).orNull())
            }
        }
        return bites.fold(full) { all, bite ->
            when (all) {
                is Region.Anywhere -> notMade()
                is Region.Nowhere -> all
                is Region.Within -> solidOr(Booleans.subtract(all.solid, bite, tolerance).orNull())
            }
        }
    }

    // No two tool solids end on the same far faces: each reaches a little further than the last.
    private var tools = 0

    private fun margin(): Double = margin * (1 + tools++.toDouble() / face.edges.size)

    private fun flat(point: Vec3): Vec2 = (point - own.frame.origin).let { Vec2(it dot own.frame.x, it dot across) }

    private fun half(plane: Plane, forward: Boolean): Body =
        halfSpaceBox(plane, forward, about to margin(), name, tolerance) ?: throw NotMade()

    private fun Aabb.holds(other: Aabb): Boolean = other.minX >= minX && other.maxX <= maxX && holdsY(other)

    private fun Aabb.holdsY(other: Aabb): Boolean = other.minY >= minY && other.maxY <= maxY && holdsZ(other)

    private fun Aabb.holdsZ(other: Aabb): Boolean = other.minZ >= minZ && other.maxZ <= maxZ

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
