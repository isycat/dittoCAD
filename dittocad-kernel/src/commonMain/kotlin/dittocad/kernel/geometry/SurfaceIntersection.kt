package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.ulp

/** How two surfaces meet. */
sealed interface SurfaceIntersection {
    /** The surfaces are the same point set. */
    data object Coincident : SurfaceIntersection

    /**
     * The curves the surfaces share, empty when they do not meet, and the points where those curves cross each other.
     * [touching] are those of [curves] along which the surfaces touch without crossing, so on neither does the curve part
     * one side of the other surface from the other.
     */
    data class Curves(val curves: List<Curve>, val crossings: List<Vec3> = emptyList(), val touching: List<Curve> = emptyList()) :
        SurfaceIntersection

    /** A surface pair the kernel cannot intersect yet; [reason] names what is missing. */
    data class Unsupported(val reason: String) : SurfaceIntersection
}

private val NO_CURVES = SurfaceIntersection.Curves(emptyList())

/** The one curve along which two surfaces touch without crossing. */
private fun touchingAlong(curve: Curve) = touchingAlong(listOf(curve))

private fun touchingAlong(curves: List<Curve>) = SurfaceIntersection.Curves(curves, touching = curves)

/**
 * The intersection of two surfaces: in closed form where one exists, otherwise as traced branches, found within
 * [region], the box where the curves are wanted. A traced curve is sought no further than [past] beyond a surface's
 * border, where one is given: a curve wanted only on two faces, which reach no further past their surfaces' borders,
 * is no curve of theirs out there. A trace is dropped where [going] says it is wanted no more.
 */
fun intersect(
    a: Surface,
    b: Surface,
    tolerance: Tolerance,
    region: Aabb? = null,
    past: Double? = null,
    going: () -> Boolean = { true },
): SurfaceIntersection = intersect(Meet(a, b, tolerance, region, past), null, going)

/** The reach past a surface's border that a search actually looks to, clamped to [region]'s border margins. */
private fun effectivePast(region: Aabb, past: Double?): Double? {
    if (past == null) return null
    val margin = region.size.length * PAST_BORDER
    return minOf(margin, maxOf(past, margin * NEAR_JUMP))
}

/** How far past a surface's border a search in [region] looks when asked for [past]. */
private fun actualReach(region: Aabb, past: Double?): Double {
    val margin = region.size.length * PAST_BORDER
    return if (past == null) margin else minOf(margin, maxOf(past, margin * NEAR_JUMP))
}

/** Whether [surface] meets a plane in closed form, without tracing over a region. */
private fun closedFormWithPlane(surface: Surface): Boolean =
    surface is Plane || surface is Cylinder || surface is Sphere || surface is Torus

/** Whether [surface] is a B-spline or offset of one. */
private fun isSplineSurface(surface: Surface): Boolean = surface is BSplineSurface || surface is OffsetSurface

/** Whether [asked] involves a B-spline or offset surface. */
private fun splinePair(asked: Meet): Boolean = isSplineSurface(asked.a) || isSplineSurface(asked.b)

/** Whether [asked] is eligible for whole-region caching across face pairs. */
private fun cachesWholeRegion(asked: Meet): Boolean = asked.region != null &&
    asked.ends.isEmpty() &&
    asked.followedPast == 0.0 &&
    !(asked.a is Plane && closedFormWithPlane(asked.b)) &&
    !(asked.b is Plane && closedFormWithPlane(asked.a))

/** Whether [asked] may reuse a wider covering trace across sub-regions: excludes 3D-cell-scaled pipes. */
private fun cachesCoveringRegion(asked: Meet): Boolean = cachesWholeRegion(asked) &&
    asked.a !is Pipe &&
    asked.b !is Pipe

/** Whether [result] for [asked] may be stored as a covering-region intersection for smaller sub-regions. */
private fun canShareCovering(asked: Meet, result: SurfaceIntersection): Boolean = cachesCoveringRegion(asked) && when (result) {
    is SurfaceIntersection.Coincident -> true
    is SurfaceIntersection.Curves ->
        splinePair(asked) || (asked.a is Torus && asked.b is Torus) || (result.touching.isEmpty() && result.crossings.isEmpty())
    is SurfaceIntersection.Unsupported -> false
}

/**
 * The face-independent ask for [asked] when its search did not depend on which faces it was asked on: skips
 * closed-form plane pairs and keeps the clamped reach [effectivePast] that traces actually use.
 */
private fun wholeAsk(asked: Meet): Meet? {
    val region = asked.region ?: return null
    return if (asked.within == null || !cachesWholeRegion(asked)) {
        null
    } else {
        asked.copy(within = null, past = effectivePast(region, asked.past))
    }
}

private fun turnedAsk(asked: Meet): Meet? = when (val within = asked.within) {
    null -> if (asked.a is Torus && asked.b is Torus) null else asked.copy(a = asked.b, b = asked.a)
    is FacePair -> asked.copy(a = asked.b, b = asked.a, within = within.turned())
    else -> null
}

private fun cachedMeeting(asked: Meet, whole: Meet?, unrestricted: Boolean, request: Meet): SurfaceIntersection? {
    meetingScope.get().active?.find(asked, whole, unrestricted, request)?.let { return it }
    val memory = memoryFor(asked)
    return memory[asked] ?: whole?.let(memory::get)
        ?: (if (unrestricted && cachesCoveringRegion(asked)) coveringMeeting(request) else null)
        ?: if (unrestricted) turnedMeeting(asked) else null
}

/**
 * What was found of the same two faces asked the other way round: they meet in the same curves whichever is named first.
 * Filling along an edge adds a piece to a solid and then takes the solid from the piece, and each asked anew. A search
 * that failed is not taken for the other way's: which face is halved differs, and the other may be found.
 */
private fun turnedMeeting(asked: Meet): SurfaceIntersection? {
    val turned = turnedAsk(asked) ?: return null
    val memory = memoryFor(turned)
    return (memory[turned] ?: wholeAsk(turned)?.let(memory::get))?.takeUnless { it is SurfaceIntersection.Unsupported }
}

private fun storeMeeting(asked: Meet, whole: Meet?, restricted: Boolean, result: SurfaceIntersection) {
    val shareWhole = !restricted && (result is SurfaceIntersection.Curves || result is SurfaceIntersection.Coincident)
    val shareCovering = shareWhole && canShareCovering(asked, result)
    if (shareCovering) rememberCovering(asked, result)
    val memory = memoryFor(asked)
    memory[if (whole != null && shareWhole) whole else asked] = result
    meetingScope.get().active?.store(asked, whole, shareWhole, shareCovering, result)
}

/**
 * [intersect] as [asked], its traced curves sought only where [wanted] says they may lie on the faces they are wanted
 * on: a curve of the surfaces that keeps off those faces is not found.
 */
internal fun intersect(asked: Meet, wanted: Wanted?, going: () -> Boolean): SurfaceIntersection {
    val request = asked.query()
    // Faces only trim a wider trace here. The exact trace keeps its original order, region and reach.
    val key = if (wanted == null && request.trimsRings()) request.copy(within = null) else request
    val unrestricted = wanted?.through == null && wanted?.from == null
    val whole = if (unrestricted) wholeAsk(key) else null
    cachedMeeting(key, whole, unrestricted, request)?.let { return it }
    TracingWork.meetings += 1
    var restricted = !unrestricted
    val result = worked(key, going, wanted) { restricted = true }
    if (going()) storeMeeting(key, whole, restricted, result)
    return result
}

/**
 * [intersect] worked out on a thread that keeps nothing of it: the thread works for another, which keeps the answer
 * ([remember]), and what it kept would hold on to the copies of the surfaces it was given ([unshared]).
 */
internal fun intersectAside(asked: Meet, going: () -> Boolean, wanted: Wanted? = null): SurfaceIntersection {
    TracingWork.meetings += 1
    return worked(asked, going, wanted)
}

/**
 * The meeting found of copies [a] and [b] of [asA] and [asB] ([unshared]) with its traced curves on [asA] and [asB]
 * themselves, the curves the meeting of those would give: a curve searches its surfaces as it is read, and the copies
 * are another thread's.
 */
internal fun SurfaceIntersection.onto(a: Surface, b: Surface, asA: Surface, asB: Surface): SurfaceIntersection {
    if (this !is SurfaceIntersection.Curves || (a === asA && b === asB)) return this
    val moved = LinkedHashMap<Curve, Curve>()
    val onto = { curve: Curve ->
        moved.getOrPut(curve) {
            when {
                curve !is IntersectionCurve -> curve
                curve.first === a && curve.second === b -> curve.onto(asA, asB)
                curve.first === b && curve.second === a -> curve.onto(asB, asA)
                else -> curve
            }
        }
    }
    return SurfaceIntersection.Curves(curves.map(onto), crossings, touching.map(onto))
}

/** What this thread kept of [intersect] asked so ([remember]), if it kept it: the answer asked here would give. */
internal fun remembered(asked: Meet): SurfaceIntersection? {
    val key = asked.query()
    val whole = wholeAsk(key)
    meetingScope.get().active?.find(key, whole, unrestricted = true, request = key)?.let { return it }
    return memoryFor(key).let { memory ->
        memory[key] ?: whole?.let(memory::get)
            ?: (if (cachesCoveringRegion(key)) coveringMeeting(key) else null)
            ?: turnedMeeting(key)
    }
}

/** Keeps [meeting] as this thread's answer to [intersect] asked so, where it was worked out on another thread's copies of [a] and [b]. */
internal fun remember(asked: Meet, meeting: SurfaceIntersection) {
    val key = asked.query()
    val shareable = meeting is SurfaceIntersection.Curves || meeting is SurfaceIntersection.Coincident
    val shareCovering = key.within == null && shareable && canShareCovering(key, meeting)
    if (shareCovering) rememberCovering(key, meeting)
    memoryFor(key)[key] = meeting
    meetingScope.get().active?.store(key, wholeAsk(key), key.within == null && shareable, shareCovering, meeting)
}

/**
 * A copy of the surface with nothing found on it yet, the same surface as a value: a thread of its own searches it,
 * keeping what it finds there, and no other thread reads what it keeps. How a B-spline bends, read once of its shape
 * and holding nothing a search finds, it shares ([BSplineSurface.shapeRead]).
 */
internal fun Surface.unshared(): Surface = if (this is BSplineSurface) {
    readTo(fileAccuracy)
} else {
    transformed(Transform.IDENTITY)
}

/** A copy of the curve with nothing found on it yet, as [Surface.unshared]: a line, a circle or an ellipse finds nothing it keeps. */
internal fun Curve.unshared(): Curve = when (this) {
    is Line, is Circle, is Ellipse -> this
    is BSplineCurve -> copy()
    is IntersectionCurve -> onto(first.unshared(), second.unshared())
    else -> transformed(Transform.IDENTITY)
}

/**
 * One surface pair's intersection as asked: the surfaces are values, so a pair asked again by an edit that left them
 * alone is the same ask. [within] names, as values, the faces the curves are wanted on, where they are asked so ([Wanted]).
 * [ends] are points where the surfaces touch that the asker knows a curve ends at, as a fillet's centre path does where
 * the fillet narrows to nothing: a branch heading for one ends there ([Marcher]), and no search of cells about it fails.
 * A branch found is followed [followedPast] further past a surface's border than a search looks, where the asker
 * wants the curve out there, as along an edge run on past where a file drew its face.
 */
internal data class Meet(
    val a: Surface,
    val b: Surface,
    val tolerance: Tolerance,
    val region: Aabb?,
    val past: Double?,
    val within: Any? = null,
    val ends: List<Vec3> = emptyList(),
    val followedPast: Double = 0.0,
)

/** The two faces, as values, a [Meet] is asked on: that on its first surface, and that on its second. */
internal data class FacePair(val first: Any, val second: Any) {
    fun turned() = FacePair(second, first)
}

/**
 * Where the curves of a meeting are wanted: on two faces, [key] as values, and nowhere a cell that [holdsNone] says
 * holds no point of the face on the surface it is seen from, which a trace's search of the region then leaves out.
 * Where [follow] is given, the curves are followed from the faces' stops instead of searched for ([followedBranches]);
 * where [through] is, the one curve wanted runs through each of its points and is followed from them ([meetingThrough]),
 * no further than the [shortWay] from the first of two to the second where only that is wanted ([branchBetween]),
 * and where it cannot be, what [missed] gives, told whether the curve was lost on the way, or its failure, stands instead;
 * where [from] is, the one curve wanted is the branch through its seed, followed to its ends ([branchFrom]), and none
 * where it is not followed there wholly.
 */
internal class Wanted(
    val key: Any,
    val holdsNone: (Cell) -> Boolean,
    val follow: Follow? = null,
    val through: List<Vec3>? = null,
    val shortWay: Boolean = false,
    val from: Seed? = null,
    val missed: (lost: Boolean) -> SurfaceIntersection.Curves? = { null },
)

/** A point of the one curve wanted, [at] on the sheets it stands on, the points the curve is known to end at, [ends], and how far [past] a border it is followed. */
internal class Seed(val at: OnSheets, val ends: List<Vec3>, val past: Double)

/**
 * A cell of a search seen from one [surface]: its [centre] and [radius], the surface's signed [distance] from the centre
 * and its unit [normal] at the nearest point, and how sharply it may [bend] within the cell.
 */
internal class Cell(val centre: Vec3, val radius: Double, val surface: Surface, val distance: Double, val normal: Vec3, val bend: Double) {
    /** The surface's point nearest the centre. */
    val nearest: Vec3 get() = centre - normal * distance
}

/** The intersections each thread worked out lately: an edit's every step meets again the surfaces it left alone. */
private val meetings = perThread { Recent<Meet, SurfaceIntersection>(MEETINGS_KEPT) { _, meeting -> knotsHeld(meeting) } }
private val formulas = perThread { Recent<Meet, SurfaceIntersection>(MEETINGS_KEPT) }

private fun Meet.simpleSection(): Boolean {
    val surface = when {
        a is Plane -> b
        b is Plane -> a
        else -> return false
    }
    return surface is Plane || surface is Cylinder || surface is Sphere
}

// A plane cuts a plane, a cylinder or a sphere independently of the search box and border allowance.
private fun Meet.query(): Meet {
    val bounded = region != null || past != null
    return when {
        bounded && within == null && simpleSection() -> copy(tolerance = tolerance.apartFromEdit, region = null, past = null)
        tolerance.beside != null -> copy(tolerance = tolerance.apartFromEdit)
        else -> this
    }
}

// Formula results from clipping boxes must not evict traces of the walls the boxes carry.
private fun memoryFor(asked: Meet): Recent<Meet, SurfaceIntersection> = if (asked.simpleSection()) formulas.get() else meetings.get()

private data class SurfacePairKey(val a: Surface, val b: Surface, val tolerance: Tolerance)

private class RegionMeeting(val region: Aabb, val reach: Double, val past: Double?, val meeting: SurfaceIntersection, val contact: Vec3?) {
    fun covers(asked: Meet, askRegion: Aabb, askReach: Double): Boolean {
        if (!containsBox(region, askRegion)) return false
        if (contact != null && (asked.within !is FacePair || !askRegion.contains(contact))) return false
        return when (meeting) {
            is SurfaceIntersection.Coincident -> past == null || (asked.past != null && past >= asked.past)
            is SurfaceIntersection.Curves ->
                reach >= askReach && (asked.within != null || (meeting.curves.isEmpty() && meeting.crossings.isEmpty()))
            is SurfaceIntersection.Unsupported -> false
        }
    }
}

/** Up to two unrestricted whole-region intersections kept for one surface pair: the largest region and a recent disjoint one. */
private class KeptRegionMeetings(val widest: RegionMeeting, val recent: RegionMeeting? = null) {
    fun covering(asked: Meet, askRegion: Aabb, askReach: Double): SurfaceIntersection? = when {
        widest.covers(asked, askRegion, askReach) -> widest.meeting
        recent != null && recent.covers(asked, askRegion, askReach) -> recent.meeting
        else -> null
    }

    fun with(added: RegionMeeting): KeptRegionMeetings = when {
        containsBox(added.region, widest.region) && added.reach >= widest.reach ->
            KeptRegionMeetings(added, recent?.takeUnless { containsBox(added.region, it.region) && added.reach >= it.reach })
        added.region.size.length > widest.region.size.length -> KeptRegionMeetings(added, widest)
        else -> KeptRegionMeetings(widest, added)
    }

    fun knots(): Long = knotsHeld(widest.meeting) + (recent?.let { knotsHeld(it.meeting) } ?: 0L)
}

private fun containsBox(outer: Aabb, inner: Aabb): Boolean = outer.minX <= inner.minX &&
    outer.maxX >= inner.maxX &&
    outer.minY <= inner.minY &&
    outer.maxY >= inner.maxY &&
    outer.minZ <= inner.minZ &&
    outer.maxZ >= inner.maxZ

/** Unrestricted whole-region intersections kept per surface pair so sub-regions reuse a wider trace. */
private val coveringMeetings = perThread { Recent<SurfacePairKey, KeptRegionMeetings>(MEETINGS_KEPT) { _, kept -> kept.knots() } }

/**
 * Per-run surface-meeting cache confined to one multi-cut operation (such as a shell), holding exact and covering
 * surface-pair meetings without [MEETINGS_KEPT] eviction until [SurfaceMeetings.cached] returns.
 */
private class MeetingCache {
    private val exact = LinkedHashMap<Meet, SurfaceIntersection>()
    private val covering = LinkedHashMap<SurfacePairKey, MutableList<RegionMeeting>>()

    fun find(asked: Meet, whole: Meet?, unrestricted: Boolean, request: Meet): SurfaceIntersection? = exact[asked]
        ?: whole?.let(exact::get)
        ?: (if (unrestricted && cachesCoveringRegion(asked)) coveringFor(request) else null)
        ?: if (unrestricted) turnedFor(asked) else null

    fun store(asked: Meet, whole: Meet?, shareWhole: Boolean, shareCovering: Boolean, result: SurfaceIntersection) {
        if (shareCovering) {
            val region = asked.region
            val torusPair = asked.a is Torus && asked.b is Torus
            val contact = if (torusPair) result.oneContact() else null
            if (region != null && (contact != null || !torusPair)) {
                val entry = RegionMeeting(region, actualReach(region, asked.past), asked.past, result, contact)
                val list = covering.getOrPut(SurfacePairKey(asked.a, asked.b, asked.tolerance)) { mutableListOf() }
                list.removeAll { containsBox(entry.region, it.region) && entry.reach >= it.reach }
                list += entry
            }
        }
        exact[if (whole != null && shareWhole) whole else asked] = result
    }

    private fun coveringFor(asked: Meet): SurfaceIntersection? {
        val region = asked.region ?: return null
        val reach = actualReach(region, asked.past)
        return covering[SurfacePairKey(asked.a, asked.b, asked.tolerance)]
            ?.firstOrNull { it.covers(asked, region, reach) }?.meeting
            ?: covering[SurfacePairKey(asked.b, asked.a, asked.tolerance)]
                ?.firstOrNull { it.covers(asked, region, reach) }?.meeting
    }

    private fun turnedFor(asked: Meet): SurfaceIntersection? {
        val turned = turnedAsk(asked) ?: return null
        return (exact[turned] ?: wholeAsk(turned)?.let(exact::get))?.takeUnless { it is SurfaceIntersection.Unsupported }
    }
}

private class MeetingScopeHolder {
    var active: MeetingCache? = null
}

private val meetingScope = perThread { MeetingScopeHolder() }

/** Scoped per-run surface-meeting cache entry point so one multi-cut run avoids evicting traced meetings. */
internal object SurfaceMeetings {
    /** Runs [block] with a surface-meeting cache confined to this call, reusing an enclosing scope if one is active. */
    fun <T> cached(block: () -> T): T {
        val holder = meetingScope.get()
        if (holder.active != null) return block()
        holder.active = MeetingCache()
        return try {
            block()
        } finally {
            holder.active = null
        }
    }
}

private fun coveringMeeting(asked: Meet): SurfaceIntersection? {
    val region = asked.region ?: return null
    val reach = actualReach(region, asked.past)
    val table = coveringMeetings.get()
    return table[SurfacePairKey(asked.a, asked.b, asked.tolerance)]?.covering(asked, region, reach)
        ?: table[SurfacePairKey(asked.b, asked.a, asked.tolerance)]?.covering(asked, region, reach)
}

private fun Meet.trimsRings(): Boolean = within is FacePair && a is Torus && b is Torus

private fun Curve.leaves(touch: Touch): Boolean = this is TouchingBranch && start.touch === touch && end == null

// The faces trim every branch from this point. A separate branch or crossing needs its own search.
private fun SurfaceIntersection.oneContact(): Vec3? {
    if (this !is SurfaceIntersection.Curves) return null
    val touch = (curves.firstOrNull() as? TouchingBranch)?.start?.touch ?: return null
    return touch.point.takeIf {
        crossings.singleOrNull() == it && curves.size == touch.directions.size && curves.all { curve -> curve.leaves(touch) }
    }
}

private fun rememberCovering(asked: Meet, meeting: SurfaceIntersection) {
    val region = asked.region ?: return
    val contact = if (asked.a is Torus && asked.b is Torus) meeting.oneContact() ?: return else null
    val entry = RegionMeeting(region, actualReach(region, asked.past), asked.past, meeting, contact)
    val table = coveringMeetings.get()
    val key = SurfacePairKey(asked.a, asked.b, asked.tolerance)
    val existing = table[key]
    table[key] = existing?.with(entry) ?: KeptRegionMeetings(entry)
}

internal const val MEETINGS_KEPT = 512

private fun worked(asked: Meet, going: () -> Boolean, wanted: Wanted?, onRestricted: () -> Unit = {}): SurfaceIntersection = with(asked) {
    when {
        b is Plane && a !is Plane -> worked(copy(a = b, b = a), going, wanted, onRestricted)
        a is Plane -> sweepAcross(a, b, tolerance) ?: withPlane(a, b, tolerance, region, going, past, wanted, onRestricted)
        a is Cylinder && b is Cylinder -> cylinderCylinder(a, b, tolerance, region)
        a is Sphere && b is Sphere -> sphereSphere(a, b, tolerance)
        a is Sphere && b is Cylinder -> cylinderSphere(b, a, tolerance)
        a is Cylinder && b is Sphere -> cylinderSphere(a, b, tolerance)
        a is Pipe && b is Pipe && apart(a, b, tolerance) -> NO_CURVES
        else -> untraced(a, b, tolerance, region, going)
            ?: traced(a, b, tolerance, region, going, past, wanted, ends, followedPast, onRestricted)
    }
}

/** Where [a] and [b] meet, found without tracing: in closed form, along a line they touch on, or along their sweep. */
private fun untraced(a: Surface, b: Surface, tolerance: Tolerance, region: Aabb?, going: () -> Boolean): SurfaceIntersection? =
    pipeTouching(a, b, tolerance, region) ?: byFormula(a, b, tolerance) ?: conesOfOneSlope(a, b, tolerance, region, going)
        ?: throughAConeApex(a, b, tolerance, region, going)
        ?: offsetCones(a, b, tolerance, region)
        ?: sweepsMeeting(a, b, tolerance)
        ?: coneSection(a, b, tolerance, region)
        ?: sphereSection(a, b, tolerance, region)

/** Where two surfaces of revolution about one axis, or two cones with one apex, meet, in closed form; null for any other pair. */
private fun aboutOneAxis(a: Surface, b: Surface, tolerance: Tolerance): SurfaceIntersection? =
    aboutATorusAxis(a, b, tolerance) ?: aboutAConesAxis(a, b, tolerance) ?: aboutASphereCentre(a, b, tolerance)
        ?: fromOneApex(a, b, tolerance)

/**
 * Whether two pipes about one spine keep apart: one's balls the other's grown or shrunk by one size all along, as a
 * blend and its offset under a shell's walls are. They are the envelopes of concentric balls, which never meet.
 */
private fun apart(a: Pipe, b: Pipe, tolerance: Tolerance): Boolean {
    if (!a.spine.coincidesWith(b.spine, tolerance)) return false
    val span = (a.spine as? EasedSpine)?.span ?: (0.0..1.0)
    val gaps = (0..APART_SAMPLES).map { k -> span.start + (span.endInclusive - span.start) * k / APART_SAMPLES }
        .map { u -> a.radiusAt(u) - b.radiusAt(u) }
    return abs(gaps.first()) > tolerance.linear && gaps.all { abs(it - gaps.first()) <= tolerance.linear }
}

private const val APART_SAMPLES = 16

/**
 * The curves along which two surfaces touch without crossing, within [region]. A plane touches a cone along a curve only
 * where it holds the apex, and a torus only where it is square to the axis: both have closed forms, so such a pair is
 * never traced for curves it could not touch along. Two cones about different axes touch only along a line through
 * both apexes ([conesTouching]).
 */
fun touchingCurves(a: Surface, b: Surface, tolerance: Tolerance, region: Aabb, going: () -> Boolean = { true }): List<Curve> {
    if (a is Cone && b is Cone && !sharesAxis(a.frame, b.frame, tolerance)) conesTouching(a, b, tolerance)?.let { return it }
    val meeting = when {
        a is Plane && (b is Cone || b is Torus) -> withPlane(a, b, tolerance, null, going)
        b is Plane && (a is Cone || a is Torus) -> withPlane(b, a, tolerance, null, going)
        else -> intersect(a, b, tolerance, region, going = going)
    }
    return (meeting as? SurfaceIntersection.Curves)?.touching.orEmpty()
}

/**
 * The line two cones about different axes touch along, if any. A cone's normal stays the same along each of its lines,
 * so along any other curve it turns round the axis; two cones whose normals agree along such a curve share their axis
 * and their slope. Cones about different axes touch only along a line of both, which runs through both apexes, where
 * their normals agree. Null where the apexes are one point, and lines of both through it are not told apart here.
 */
private fun conesTouching(a: Cone, b: Cone, tolerance: Tolerance): List<Curve>? {
    val (from, to) = listOf(a, b).map { it.closings().singleOrNull()?.point ?: return null }
    val between = to - from
    if (between.length <= tolerance.linear) return null
    // Past either apex, where the line may lie on both cones' sides rather than across one's apex from it, and between
    // the two, where it does if the cones open towards each other.
    val touches = listOf(to + between, from - between, from + between / 2.0).any { p ->
        abs(a.signedDistance(p)) <= tolerance.linear && abs(b.signedDistance(p)) <= tolerance.linear &&
            (a.gradient(p).normalized() cross b.gradient(p).normalized()).length <= tolerance.angular
    }
    return if (touches) listOf(Line(from, between / between.length)) else emptyList()
}

/**
 * Where a torus meets a cylinder, a cone or another torus about its own axis, in closed form, or is the same torus,
 * however its seam lies; null for any other pair.
 */
private fun aboutATorusAxis(a: Surface, b: Surface, tolerance: Tolerance): SurfaceIntersection? = when {
    a is Cylinder && b is Torus && sharesAxis(a, b, tolerance) -> cylinderTorus(a, b, tolerance)
    a is Torus && b is Cylinder && sharesAxis(b, a, tolerance) -> cylinderTorus(b, a, tolerance)
    a is Cone && b is Torus && sharesAxis(a.frame, b, tolerance) -> coneTorus(a, b, tolerance)
    a is Torus && b is Cone && sharesAxis(b.frame, a, tolerance) -> coneTorus(b, a, tolerance)
    a is Torus && b is Torus && a.coincidesWith(b, tolerance, a.frame.origin) -> SurfaceIntersection.Coincident
    a is Torus && b is Torus && sharesAxis(a, b, tolerance) -> torusTorus(a, b, tolerance)
    else -> null
}

/**
 * Where a cylinder meets a cone about another axis, along the cylinder's lines ([rulingBranches]): each crosses the
 * cone's quadric in a proper quadratic unless it runs along the cone's sides, `1 − (1 + slope²)·cos²` of the angle between
 * the axes nought. The quadric holds both nappes, and only the branches on the one the cone's radius runs on to are had;
 * a branch keeps to its nappe unless it runs through the apex. Null for any other pair, where a line runs along the
 * sides or the cylinder holds the apex, and where a branch cannot be followed: the region is then searched.
 */
private fun cylinderCone(a: Surface, b: Surface, tolerance: Tolerance): SurfaceIntersection? = when {
    a is Cylinder && b is Cone -> cylinderCone(a, b, tolerance)
    a is Cone && b is Cylinder -> cylinderCone(b, a, tolerance)
    else -> null
}

private fun cylinderCone(cylinder: Cylinder, cone: Cone, tolerance: Tolerance): SurfaceIntersection? {
    val along = cylinder.frame.z dot cone.frame.z
    val apex = cone.frame.origin - cone.frame.z * (cone.radius / cone.slope)
    val followed = abs(cone.slope) > tolerance.angular && abs(1.0 - (1.0 + cone.slope * cone.slope) * along * along) > tolerance.angular &&
        abs(cylinder.signedDistance(apex)) > tolerance.linear
    val onNappe = { p: Vec3 -> cone.radius + cone.slope * ((p - cone.frame.origin) dot cone.frame.z) > 0.0 }
    return if (followed) outcomeOf { rulingBranches(cylinder, cone, cone::quadric, tolerance, onNappe) }.orNull() else null
}

/**
 * Where two cones of one slope about parallel axes meet. Their quadrics differ only in terms of the first degree, so
 * all the two share lies in one plane, and that plane meets a cone in closed form; of those curves the ones on the
 * nappe the other cone's radius runs on to are had. Where the other cone's apex lies on the first, the plane holds the
 * line through both apexes and the two touch along it ([conesTouching]), or a curve runs through that apex from one
 * nappe to the other, which is not worked here. Null for that, for any other pair, and for cones about one axis.
 */
private fun conesOfOneSlope(a: Surface, b: Surface, tolerance: Tolerance, region: Aabb?, going: () -> Boolean): SurfaceIntersection? {
    if (a !is Cone || b !is Cone) return null
    val alike = abs(a.slope) > tolerance.angular && (b.frame.z cross a.frame.z).length <= tolerance.angular &&
        abs(abs(a.slope) - abs(b.slope)) <= tolerance.angular
    return if (alike) inTheirOnePlane(a, b, tolerance, region, going) else null
}

private fun Cone.opening() = if (slope > 0.0) frame.z else -frame.z

// The greatest projection on n of any ray from the apex, per unit of axial travel.
private fun Cone.recedes(n: Vec3, margin: Double): Boolean = (n dot opening()) + abs(slope) * hypot(n dot frame.x, n dot frame.y) < -margin

private fun apart(a: Cone, b: Cone, tolerance: Tolerance): Boolean {
    val centres = b.frame.origin - a.frame.origin
    val span = centres + a.frame.z * (a.radius / a.slope) - b.frame.z * (b.radius / b.slope)
    val axis = a.opening()
    val rise = span dot axis
    val offset = span - axis * rise
    val width = offset.length
    val reach = maxOf(abs(a.slope), abs(b.slope)) * rise
    if (rise <= 0.0 || width <= reach) return false
    // A plane inclined midway between the wider cone's side and the line through the apexes.
    val normal = offset * (rise / width) - axis * ((width + reach) / 2.0)
    val length = normal.length
    val margin = tolerance.angular * length
    return (span dot normal) > tolerance.linear * length && a.recedes(normal, margin) && b.recedes(-normal, margin)
}

private fun inTheirOnePlane(a: Cone, b: Cone, tolerance: Tolerance, region: Aabb?, going: () -> Boolean): SurfaceIntersection? {
    val z = a.frame.z
    // Heights are measured along the first cone's axis from its origin; the second's slope is turned to run that way.
    val to = b.frame.origin - a.frame.origin
    val height = to dot z
    val aside = to - z * height
    val slope = if ((b.frame.z dot z) > 0.0) b.slope else -b.slope
    val (wide, other) = a.radius to b.radius - slope * height
    val normal = z * (2.0 * (a.slope * wide - slope * other)) - aside * 2.0
    val level = other * other - wide * wide - (aside dot aside)
    val apex = b.frame.origin - b.frame.z * (b.radius / b.slope)
    val widthAt = { p: Vec3 -> b.radius + b.slope * ((p - b.frame.origin) dot b.frame.z) }
    val onNappe = { curve: Curve -> listOf(0.0, 1.0).map { widthAt(curve.point(it)) }.maxBy(::abs) > 0.0 }
    return when {
        aside.length <= tolerance.linear -> null
        abs(a.signedDistance(apex)) <= tolerance.linear -> conesTouching(a, b, tolerance)?.takeIf { it.isNotEmpty() }?.let(::touchingAlong)
        a.slope * slope < 0.0 && apart(a, b, tolerance) -> NO_CURVES
        else -> {
            val shared = Plane(Frame.fromZ(a.frame.origin + normal * (level / (normal dot normal)), normal))
            (withPlane(shared, a, tolerance, region, going) as? SurfaceIntersection.Curves)?.let { met ->
                SurfaceIntersection.Curves(
                    met.curves.filter(onNappe),
                    met.crossings.filter {
                        widthAt(it) > 0.0
                    },
                    met.touching.filter(onNappe),
                )
            }
        }
    }
}

/**
 * Where two surfaces meet in closed form or along a formula followed: about one axis ([aboutOneAxis]), a cylinder and
 * a cone along the cylinder's lines ([cylinderCone]), or two tubes of one radius whose spines touch in one plane
 * ([tubesRunningOn]). Null for any other pair.
 */
private fun byFormula(a: Surface, b: Surface, tolerance: Tolerance): SurfaceIntersection? =
    aboutOneAxis(a, b, tolerance) ?: cylinderCone(a, b, tolerance) ?: tubesRunningOn(a, b, tolerance)

/** Where a cone meets a cylinder or a cone about its own axis, in closed form; null for any other pair. */
private fun aboutAConesAxis(a: Surface, b: Surface, tolerance: Tolerance): SurfaceIntersection? = when {
    a is Cone && b is Cylinder && sharesAxis(a.frame, b.frame, tolerance) -> coneCylinder(a, b, tolerance)
    a is Cylinder && b is Cone && sharesAxis(b.frame, a.frame, tolerance) -> coneCylinder(b, a, tolerance)
    a is Cone && b is Cone && sharesAxis(a.frame, b.frame, tolerance) -> coneCone(a, b, tolerance)
    else -> null
}

/**
 * The branch where [a] and [b] meet that runs through [near], a point of both where they cross, followed through
 * [region] from there with no search of the region for every branch: as a moved edge's curve, which runs through its
 * corners, is found first. Null where the pair has a closed form or is traced in smooth pieces, where the two lie near
 * level with each other at [near], and where no branch is followed from it; the region is then searched. The branch
 * ends at any of [ends], points the two touch at that it is known to end at, and is followed [past] a border as far
 * as points it must reach lie out there ([branchNear]).
 */
internal fun tracedThrough(
    a: Surface,
    b: Surface,
    tolerance: Tolerance,
    region: Aabb,
    near: Vec3,
    ends: List<Vec3> = emptyList(),
    past: Double = 0.0,
): IntersectionCurve? = formulaBranchNear(a, b, near, tolerance) ?: when {
    !tracedPair(a, b, tolerance) -> null
    smoothPieces(a).size > 1 || smoothPieces(b).size > 1 -> null
    (a.gradient(near).normalized() cross b.gradient(near).normalized()).length < CROSSING -> null
    a.coincidesWith(b, tolerance, region.center) -> null
    else -> branchNear(a, b, near, region, ends, past)
}

private fun formulaBranchNear(a: Surface, b: Surface, near: Vec3, tolerance: Tolerance): IntersectionCurve? = when {
    a is Plane && b is Torus -> tubeBranchNear(a, b, near, tolerance)
    b is Plane && a is Torus -> tubeBranchNear(b, a, near, tolerance)
    else -> rulingBranchNear(a, b, near, tolerance)
}

/** Whether [a] and [b] meet in a traced curve with no closed form, safe to follow from a single crossing point. */
private fun tracedPair(a: Surface, b: Surface, tolerance: Tolerance): Boolean = when {
    a.followedOver || b.followedOver -> true
    a is Cone && b is Cone -> skewCones(a, b, tolerance)
    nonCoaxialTorus(a, b, tolerance) || nonCoaxialTorus(b, a, tolerance) -> true
    else -> offAxisSphereCone(a, b, tolerance) || offAxisSphereCone(b, a, tolerance)
}

private fun nonCoaxialTorus(a: Surface, b: Surface, tolerance: Tolerance): Boolean = a is Torus && when (b) {
    is Cylinder -> !sharesAxis(b, a, tolerance)
    is Cone -> !sharesAxis(b.frame, a, tolerance)
    is Torus -> !sharesAxis(a, b, tolerance)
    is Sphere -> !throughCentre(a.frame, b, tolerance)
    else -> false
}

private fun offAxisSphereCone(a: Surface, b: Surface, tolerance: Tolerance): Boolean =
    a is Sphere && b is Cone && !throughCentre(b.frame, a, tolerance)

private fun skewCones(a: Cone, b: Cone, tolerance: Tolerance): Boolean {
    if (abs(a.slope) <= tolerance.angular || abs(b.slope) <= tolerance.angular) return false
    val parallel = (a.frame.z cross b.frame.z).length <= tolerance.angular
    if (parallel && (sharesAxis(a.frame, b.frame, tolerance) || abs(abs(a.slope) - abs(b.slope)) <= tolerance.angular)) return false
    val apexA = a.frame.origin - a.frame.z * (a.radius / a.slope)
    val apexB = b.frame.origin - b.frame.z * (b.radius / b.slope)
    return abs(b.signedDistance(apexA)) > tolerance.linear && abs(a.signedDistance(apexB)) > tolerance.linear
}

/** The least sine of the angle between two surfaces' normals at a point for a branch to be followed from it alone. */
internal const val CROSSING = 0.05

/**
 * What [holds] says of the surfaces as far as two faces reach past their borders: [past], which is that reach and the
 * tolerance, the reach given to [holds]. False where no [past] is given.
 */
private fun proven(past: Double?, tolerance: Tolerance, holds: (Double) -> Boolean): Boolean =
    holds(maxOf((past ?: return false) - tolerance.linear, 0.0))

/** Whether this is a B-spline that lies on [quadric] as far as faces [reach] past its border ([liesOn]). */
private fun Surface.liesOnQuadric(quadric: Surface, tolerance: Tolerance, reach: Double): Boolean =
    this is BSplineSurface && liesOn(quadric, tolerance, reach)

/**
 * Whether [a] is a B-spline or offset of one that keeps to one side of [b], crossing it nowhere within [region]:
 * where it runs on past its border by [reach], from as far out as that.
 */
private fun beside(a: Surface, b: Surface, tolerance: Tolerance, reach: Double, region: Aabb): Boolean = when {
    a is BSplineSurface -> (b is Plane && hullClearOfPlane(a.hull, b, reach, tolerance)) ||
        a.keepsToOneSideOf(b, tolerance, reach, region.grown(reach))
    a is OffsetSurface && b.hasConvexDistance ->
        (b is Plane && hullClearOfPlane(a.hull, b, reach, tolerance)) || a.bends.clearOf(b, region, reach, tolerance) ||
            (b is Plane && offsetClearOfPlane(a, b, tolerance, reach, region))
    else -> false
}

/** Whether two bounded surfaces' hulls, each grown by [reach], keep apart by more than [tolerance]. */
private fun hullsApart(a: Surface, b: Surface, tolerance: Tolerance, reach: Double): Boolean {
    val first = (a as? BSplineSurface)?.hull ?: (a as? OffsetSurface)?.hull ?: return false
    val second = (b as? BSplineSurface)?.hull ?: (b as? OffsetSurface)?.hull ?: return false
    return !first.grown(reach).overlaps(second.grown(reach), tolerance.linear)
}

/** Whether [hull] grown by [reach] lies strictly on one side of [plane] beyond [tolerance]. */
private fun hullClearOfPlane(hull: Aabb, plane: Plane, reach: Double, tolerance: Tolerance): Boolean {
    val n = plane.frame.z
    val extent = (abs(n.x) * hull.size.x + abs(n.y) * hull.size.y + abs(n.z) * hull.size.z) / 2.0 + reach
    return abs(plane.signedDistance(hull.center)) > extent + tolerance.linear
}

/** Whether [offset] keeps strictly off [plane] within [region], reaching [reach] past its border. */
private fun offsetClearOfPlane(offset: OffsetSurface, plane: Plane, tolerance: Tolerance, reach: Double, region: Aabb): Boolean {
    val margin = abs(offset.distance) + reach
    val shift = margin + tolerance.linear * 2.0
    val near = region.grown(margin)
    val n = plane.frame.z
    val plus = Plane(Frame(plane.frame.origin + n * shift, plane.frame.x, plane.frame.y))
    val minus = Plane(Frame(plane.frame.origin - n * shift, plane.frame.x, plane.frame.y))
    return offset.base.keepsOff(plus, tolerance, natural = true, near) ||
        offset.base.keepsOff(minus, tolerance, natural = false, near)
}

/** Whether [a] and [b] keep strictly apart within [region], reaching [reach] past their borders. */
private fun apartIn(a: Surface, b: Surface, tolerance: Tolerance, reach: Double, region: Aabb): Boolean =
    beside(a, b, tolerance, reach, region) || beside(b, a, tolerance, reach, region) || hullsApart(a, b, tolerance, reach)

/** Branches traced within [region], for a pair with no closed form. */
private fun traced(
    a: Surface,
    b: Surface,
    tolerance: Tolerance,
    region: Aabb?,
    going: () -> Boolean,
    past: Double? = null,
    wanted: Wanted? = null,
    ends: List<Vec3> = emptyList(),
    followedPast: Double = 0.0,
    onRestricted: () -> Unit = {},
): SurfaceIntersection = when {
    region == null -> SurfaceIntersection.Unsupported("a curve with no closed form is traced only within the region where it is wanted")
    a.coincidesWith(b, tolerance, region.center) ||
        proven(past, tolerance) { a.liesOnQuadric(b, tolerance, it) || b.liesOnQuadric(a, tolerance, it) } ->
        SurfaceIntersection.Coincident
    proven(past, tolerance) { apartIn(a, b, tolerance, it, region) } -> {
        val saddle = grazingSaddle(a, b, tolerance, region, wanted)
        val planePair = planeAndSmoothSpline(a, b)
        val hullClear = planePair != null &&
            proven(past, tolerance) { hullClearOfPlane(planePair.second.hull, planePair.first, it, tolerance) }
        if (saddle != null || (planePair != null && !hullClear)) onRestricted()
        saddle ?: NO_CURVES
    }
    else -> tracedInRegion(a, b, tolerance, region, going, past, wanted, ends, followedPast, onRestricted)
}

private fun tracedInRegion(
    a: Surface,
    b: Surface,
    tolerance: Tolerance,
    region: Aabb,
    going: () -> Boolean,
    past: Double? = null,
    wanted: Wanted? = null,
    ends: List<Vec3> = emptyList(),
    followedPast: Double = 0.0,
    onRestricted: () -> Unit = {},
): SurfaceIntersection {
    val found = intersectionOrGap {
        val smooth = smoothPieces(a).size == 1 && smoothPieces(b).size == 1
        smooth.takeIf { it }?.let { splineQuadricBranches(a, b, region, past, going) }
            ?: wanted?.takeIf { smooth }?.let { followedAsWanted(a, b, tolerance, region, it) }?.also { onRestricted() }
            ?: tracedBySmoothPieces(a, b, tolerance, region) { one, other, within ->
                (if (smooth) null else splineQuadricBranches(one, other, within, past, going))
                    ?: tracedBranches(one, other, within, going, past, wanted, ends, followedPast, onRestricted)
            }
    }
    return if (found is SurfaceIntersection.Unsupported) {
        saddleBranches(a, b, tolerance, region, wanted)?.also { onRestricted() } ?: found
    } else {
        found
    }
}

/**
 * The curves [wanted] has followed with no search of [region]: from the faces' stops, through its points, or from its
 * seed. Null where it asks none of these, or where its points or stops cannot be followed through and nothing is taken
 * instead.
 */
private fun followedAsWanted(a: Surface, b: Surface, tolerance: Tolerance, region: Aabb, wanted: Wanted): SurfaceIntersection.Curves? =
    wanted.follow?.let { followedBranches(a, b, region, it) }
        ?: wanted.through?.let { points ->
            var lost = false
            points.takeIf { wanted.shortWay && it.size == 2 }
                ?.let { (from, to) -> branchBetween(a, b, tolerance, from to to) }?.let { SurfaceIntersection.Curves(listOf(it)) }
                ?: branchThrough(a, b, tolerance, region, points) { lost = true }
                ?: wanted.missed(lost)
        }
        ?: wanted.from?.let { SurfaceIntersection.Curves(listOfNotNull(branchFrom(a, b, it, region))) }

/**
 * The branches of each smooth piece of [a] with each of [b]. A B-spline surface with a crease is traced piece by piece:
 * along a crease it has two normals, and no curve is followed across one. Each piece's curve runs on past the crease,
 * off the surface, along the piece's own slope there; the points where the creases meet the other surface are given
 * as crossings, so a curve is parted there and only its stretch on the surface is kept. Each pair of pieces is traced
 * where both reach ([sharedReach]), by [trace].
 */
private fun tracedBySmoothPieces(
    a: Surface,
    b: Surface,
    tolerance: Tolerance,
    region: Aabb,
    trace: (Surface, Surface, Aabb) -> SurfaceIntersection.Curves,
): SurfaceIntersection.Curves {
    val (inA, inB) = smoothPieces(a) to smoothPieces(b)
    if (inA.size == 1 && inB.size == 1) return trace(a, b, region)
    val found = inA.flatMap { pieceOfA ->
        inB.mapNotNull { pieceOfB -> sharedReach(region, pieceOfA, pieceOfB)?.let { trace(pieceOfA, pieceOfB, it) } }
    }
    val atCreases = creasePoints(a, b, tolerance) + creasePoints(b, a, tolerance)
    return SurfaceIntersection.Curves(
        joinedAcross(found.flatMap { it.curves }, atCreases.filter { region.contains(it, tolerance.linear) }, a to b, tolerance),
        found.flatMap { it.crossings } + atCreases.filter { region.contains(it, tolerance.linear) },
        found.flatMap { it.touching },
    )
}

/**
 * [curves] with those of two pieces that pass a point of a crease [at] running the same way made one: across a crease a
 * B-spline only lets itself turn a corner, and where it runs on smoothly the curve does too ([joinedAcross]).
 */
private fun joinedAcross(curves: List<Curve>, at: List<Vec3>, whole: Pair<Surface, Surface>, tolerance: Tolerance): List<Curve> =
    at.fold(curves) { now, crease ->
        // A piece's curve runs on past its crease, off the piece. Beside the point a surface closes to, where every crease
        // ends, a crease's point it comes by out there is not its own, and no point of the curve is settled on there.
        val passes = { curve: IntersectionCurve, point: Vec3 ->
            curve.trace.passes(point, curve.errorBound + tolerance.linear) &&
                !curve.runsOnPast(point, tolerance.linear) &&
                curve.point(curve.parameter(point)).distanceTo(point) <= tolerance.linear
        }
        val through = now.filterIsInstance<IntersectionCurve>().filter { it.period == null && passes(it, crease) }
        // Two that meet at another crease too close a loop between them, as round a surface closed on itself: they stay two.
        val once = { one: IntersectionCurve, other: IntersectionCurve ->
            at.none { it.distanceTo(crease) > tolerance.linear && passes(one, it) && passes(other, it) }
        }
        through.flatMap { one -> through.filter { it !== one && once(one, it) }.map { one to it } }.firstNotNullOfOrNull { (one, other) ->
            one.joinedAcross(other, crease, whole, tolerance.angular)?.let { joined -> now.filter { it !== one && it !== other } + joined }
        } ?: now
    }

/**
 * The part of [region] a curve of the pieces [a] and [b] is sought in: where both reach, each as far as its control
 * points and as far past them as a curve is followed past a border of the region; null where they reach none of it
 * together. A piece's curve runs on past a crease no further than its own size allows, and a piece far from the region
 * is asked nothing.
 */
private fun sharedReach(region: Aabb, a: Surface, b: Surface): Aabb? {
    val past = (region.size.length * PAST_BORDER).let { Vec3(it, it, it) }
    val reach = listOf(a, b).mapNotNull { (it as? BSplineSurface)?.hull ?: (it as? OffsetSurface)?.hull }.fold(region) { within, hull ->
        within.intersection(Aabb(hull.min - past, hull.max + past))
    }
    return reach.takeIf { it.size.x > 0.0 && it.size.y > 0.0 && it.size.z > 0.0 }
}

private fun smoothPieces(surface: Surface): List<Surface> = when (surface) {
    is BSplineSurface -> surface.smoothPieces
    is OffsetSurface -> surface.smoothPieces
    else -> listOf(surface)
}

/** Where the creases of [creased] meet [other]. */
private fun creasePoints(creased: Surface, other: Surface, tolerance: Tolerance): List<Vec3> =
    (creased as? BSplineSurface)?.creaseCurves.orEmpty().flatMap { crease ->
        curveSurfaceContact(crease, crease.from, crease.to, other, tolerance).parameters.map(crease::point)
    }

/** The curves [find] gives, or the gap it ran into, such as a point where the surfaces osculate. */
private fun intersectionOrGap(find: () -> SurfaceIntersection.Curves): SurfaceIntersection = when (val found = outcomeOf(find)) {
    is Outcome.Done -> found.value
    is Outcome.Failed -> SurfaceIntersection.Unsupported(found.failure.message)
}

private fun withPlane(
    plane: Plane,
    other: Surface,
    tolerance: Tolerance,
    region: Aabb?,
    going: () -> Boolean,
    past: Double? = null,
    wanted: Wanted? = null,
    onRestricted: () -> Unit = {},
): SurfaceIntersection = when (other) {
    is Plane -> planePlane(plane, other, tolerance)
    is Cylinder -> planeCylinder(plane, other, tolerance)
    is Sphere -> planeSphere(plane, other, tolerance)
    // The inner lobe of a torus whose tube passes its axis ([Torus.major] negative) is half of what the tube's circles
    // sweep: a plane across it is followed along the lobe, not worked out along circles that run on into the other half.
    is Torus -> if (other.major < 0.0 && !square(plane, other.frame.z, tolerance) && !holdsAxis(plane, other.frame, tolerance)) {
        traced(plane, other, tolerance, region, going, past, wanted, onRestricted = onRestricted)
    } else {
        withTorus(plane, other, tolerance, region)
    }
    is Cone -> when {
        square(plane, other.frame.z, tolerance) -> planeCone(plane, other, tolerance)
        throughApex(plane, other, tolerance) -> apexLines(plane, other, tolerance)
        else -> coneEllipse(plane, other, tolerance) ?: region?.let { coneParabola(plane, other, tolerance, it) }
            ?: traced(plane, other, tolerance, region, going, past, wanted, onRestricted = onRestricted)
    }
    is Pipe -> pipeClear(plane, other, tolerance) ?: other.normalSections(plane, tolerance, region)
        ?: pipeOnSurface(plane, other, tolerance, region)
        ?: traced(plane, other, tolerance, region, going, past, wanted, onRestricted = onRestricted)
    is Ruled -> alongARail(plane, other, tolerance)
        ?: traced(plane, other, tolerance, region, going, past, wanted, onRestricted = onRestricted)
    is BSplineSurface, is OffsetSurface ->
        traced(plane, other, tolerance, region, going, past, wanted, onRestricted = onRestricted)
}

/**
 * Where [plane] meets [ruled], one of whose curves lies in it: along that curve, and along each ruling whose other end
 * lies in the plane too. A ruling's point lies off the plane in proportion to how far along it it lies, so the rest of
 * the surface is off it, on the side its ruling's other end is. The rulings are those over the stretch the surface
 * runs ([Ruled.runs]). Two walls' sides along one straight edge, a cone's flat and a B-spline's ruled one where the
 * faces meet a ten-thousandth of a radian off smooth, lie within the tolerance of each other a micron from the edge:
 * a search of the region for where they meet walked 200,000 cells. A ruling along which the other end only touches the
 * plane, its distance on one side either way, is one the two touch along. Null where neither curve lies in the plane or
 * the surface does not say where it runs.
 */
private fun alongARail(plane: Plane, ruled: Ruled, tolerance: Tolerance): SurfaceIntersection? {
    val range = ruled.runs ?: return null
    val (rail, far) = listOf(ruled.first to ruled.second, ruled.second to ruled.first)
        .firstOrNull { (curve, _) -> curve.liesIn(plane, tolerance) } ?: return null
    val contact = curveSurfaceContact(far, range.start, range.endInclusive, plane, tolerance)
    if (contact.liesOnSurface) return SurfaceIntersection.Coincident
    val roots = contact.parameters.sorted()
    val sides = (listOf(range.start) + roots + range.endInclusive).zipWithNext { from, to ->
        plane.signedDistance(far.point((from + to) / 2))
    }
    val rulings = roots.mapIndexedNotNull { k, u ->
        val (foot, end) = rail.point(u) to far.point(u)
        val way = end - foot
        if (way.length <= tolerance.linear) return@mapIndexedNotNull null
        Triple(foot, Line(foot, way / way.length), sides[k] * sides[k + 1] > 0.0)
    }
    return SurfaceIntersection.Curves(
        listOf(rail) + rulings.map { it.second },
        rulings.map { it.first },
        rulings.filter { it.third }.map { it.second },
    )
}

/** Whether a line or a circle lies in [plane]; false for any other curve. */
private fun Curve.liesIn(plane: Plane, tolerance: Tolerance): Boolean = when (this) {
    is Line -> abs(direction.normalized() dot plane.frame.z) <= tolerance.angular && abs(plane.signedDistance(origin)) <= tolerance.linear
    is Circle -> (frame.z cross plane.frame.z).length <= tolerance.angular && abs(plane.signedDistance(frame.origin)) <= tolerance.linear
    else -> false
}

/**
 * Where [plane] meets [torus]: in closed form square to its axis or holding it; else along its tube's branches, which
 * are the same whatever region they are wanted in, and are kept as asked of none.
 */
private fun withTorus(plane: Plane, torus: Torus, tolerance: Tolerance, region: Aabb?): SurfaceIntersection = when {
    square(plane, torus.frame.z, tolerance) -> planeTorus(plane, torus, tolerance)
    holdsAxis(plane, torus.frame, tolerance) -> torusAcross(plane, torus)
    region != null -> intersect(plane, torus, tolerance)
    else -> intersectionOrGap { tubeBranches(plane, torus, tolerance) }
}

/**
 * Where a pipe touches a cylinder, a sphere or a torus all along, as [pipeOnSurface]; null for any other pair, or where
 * it does not.
 */
private fun pipeTouching(a: Surface, b: Surface, tolerance: Tolerance, region: Aabb?): SurfaceIntersection? {
    val measured = { s: Surface -> s is Cylinder || s is Sphere || s is Torus }
    return when {
        a is Pipe && measured(b) -> pipeOnSurface(b, a, tolerance, region)
        b is Pipe && measured(a) -> pipeOnSurface(a, b, tolerance, region)
        a is Pipe && rollsOn(a, b) -> touchingAlong(ContactCurve(a.spine, b))
        b is Pipe && rollsOn(b, a) -> touchingAlong(ContactCurve(b.spine, a))
        else -> null
    }
}

/**
 * Whether every ball of [pipe] touches [surface] by how its spine was made: traced where [surface]'s offset by the
 * pipe's radius meets another, as a rolling ball's centre path between two faces is. Their meeting is that touch,
 * which a trace cannot follow, for a cone or a B-spline as for a surface whose distance is measured.
 */
private fun rollsOn(pipe: Pipe, surface: Surface): Boolean {
    val spine = pipe.spine as? IntersectionCurve ?: return false
    if (pipe.varies) return false
    val offsets = listOf(pipe.radius, -pipe.radius).mapNotNull { outcomeOf { surface.offset(it) }.orNull() }
    return offsets.any { offset -> listOf(spine.first, spine.second).any { sameRunOn(it, offset) } }
}

/** Whether two offsets are one B-spline's, the same way and as far, one of them of it run on past its borders. */
private fun sameRunOn(a: Surface, b: Surface): Boolean =
    a is OffsetSurface && b is OffsetSurface && a.distance == b.distance && (a.base.runsOn(b.base) || b.base.runsOn(a.base))

/**
 * Where every ball of [pipe] over [region] touches [surface], as a fillet's canal touches a face it rounds into: the two
 * touch along the balls' feet on the surface and do not cross, which a trace cannot follow. Null where any ball does
 * not. [surface]'s signed distance is the true distance from it: a plane's, a cylinder's, a sphere's or a torus's.
 */
private fun pipeOnSurface(surface: Surface, pipe: Pipe, tolerance: Tolerance, region: Aabb?): SurfaceIntersection? {
    val spine = pipe.spine
    val (low, high) = spine.period?.let { 0.0 to it } ?: region?.corners?.map(spine::parameter)?.let { it.min() to it.max() } ?: return null
    val touches = (0..TOUCH_SAMPLES).all { step ->
        val u = low + (high - low) * step / TOUCH_SAMPLES
        abs(abs(surface.signedDistance(spine.point(u))) - pipe.radiusAt(u)) <= tolerance.linear
    }
    return if (touches && high > low) touchingAlong(ContactCurve(spine, surface)) else null
}

/**
 * One contact curve where all the balls of [pipe] touch [plane]. None where only a single ball touches, as a sphere off a plane meets
 * it at no curve ([planeSphere]); null where that is not known in closed form. Along a circle or an ellipse the spine's
 * height above the plane is a constant and a turning amplitude: a fillet carried round a rounded corner touches the
 * flat side the corner runs on into at one point, where its contact passes from the one onto the other, and a trace
 * started there has no way to go.
 */
private fun pipeClear(plane: Plane, pipe: Pipe, tolerance: Tolerance): SurfaceIntersection? {
    if (pipe.varies) return null
    val normal = plane.frame.z
    val (centre, amplitude) = when (val spine = pipe.spine) {
        is Circle -> spine.frame.origin to spine.radius * hypot(spine.frame.x dot normal, spine.frame.y dot normal)
        is Ellipse -> spine.frame.origin to hypot(spine.major * (spine.frame.x dot normal), spine.minor * (spine.frame.y dot normal))
        else -> return null
    }
    val gap = abs(plane.signedDistance(centre)) - pipe.radius
    if (abs(gap) + amplitude <= tolerance.linear) return touchingAlong(ContactCurve(pipe.spine, plane))
    return NO_CURVES.takeIf { gap - amplitude >= -tolerance.linear }
}

/** The balls of a pipe sampled to find whether it touches a plane all along. */
private const val TOUCH_SAMPLES = 16

/** Whether the plane is square to [axis]. */
private fun square(plane: Plane, axis: Vec3, tolerance: Tolerance) = (plane.frame.z cross axis).length <= tolerance.angular

/** A circle, a touching point (no curve) or nothing, where a plane is [distance] from a sphere's centre. */
private fun planeSphere(plane: Plane, sphere: Sphere, tolerance: Tolerance): SurfaceIntersection {
    val distance = plane.signedDistance(sphere.frame.origin)
    val gap = abs(distance) - sphere.radius
    if (gap >= -tolerance.linear) return NO_CURVES
    val centre = sphere.frame.origin - plane.frame.z * distance
    val radius = sqrt(sphere.radius * sphere.radius - distance * distance)
    return SurfaceIntersection.Curves(listOf(Circle(Frame.fromZ(centre, plane.frame.z), radius)))
}

private fun sphereSphere(a: Sphere, b: Sphere, tolerance: Tolerance): SurfaceIntersection {
    val between = b.frame.origin - a.frame.origin
    val apart = between.length
    if (apart <= tolerance.linear) {
        return if (abs(a.radius - b.radius) <= tolerance.linear) SurfaceIntersection.Coincident else NO_CURVES
    }
    val touchingOrApart = apart >= a.radius + b.radius - tolerance.linear || apart <= abs(a.radius - b.radius) + tolerance.linear
    if (touchingOrApart) return NO_CURVES
    val along = (apart * apart + a.radius * a.radius - b.radius * b.radius) / (2.0 * apart)
    val axis = between / apart
    val circle = Circle(Frame.fromZ(a.frame.origin + axis * along, axis), sqrt(a.radius * a.radius - along * along))
    return SurfaceIntersection.Curves(listOf(circle))
}

/** Circles where a cylinder's axis passes through a sphere's centre; elsewhere the branches along the cylinder's lines. */
private fun cylinderSphere(cylinder: Cylinder, sphere: Sphere, tolerance: Tolerance): SurfaceIntersection {
    val axis = cylinder.frame.z
    val offset = sphere.frame.origin - cylinder.frame.origin
    val foot = cylinder.frame.origin + axis * (offset dot axis)
    if (foot.distanceTo(sphere.frame.origin) > tolerance.linear) {
        return intersectionOrGap { rulingBranches(cylinder, sphere, sphere::quadric, tolerance) }
    }
    val excess = sphere.radius - cylinder.radius
    val circle = { height: Double ->
        Circle(Frame(sphere.frame.origin + axis * height, cylinder.frame.x, cylinder.frame.y), cylinder.radius)
    }
    return when {
        excess < -tolerance.linear -> NO_CURVES
        excess <= tolerance.linear -> touchingAlong(circle(0.0))
        else -> {
            val height = sqrt(sphere.radius * sphere.radius - cylinder.radius * cylinder.radius)
            SurfaceIntersection.Curves(listOf(circle(-height), circle(height)))
        }
    }
}

private fun planePlane(a: Plane, b: Plane, tolerance: Tolerance): SurfaceIntersection {
    val direction = a.frame.z cross b.frame.z
    val sine = direction.length
    if (sine <= tolerance.angular) {
        val apart = abs(b.signedDistance(a.frame.origin))
        return if (apart <= tolerance.linear) SurfaceIntersection.Coincident else NO_CURVES
    }
    val unit = direction / sine
    val aOffset = a.frame.origin dot a.frame.z
    val bOffset = b.frame.origin dot b.frame.z
    val origin = (((b.frame.z * aOffset) - (a.frame.z * bOffset)) cross direction) / (sine * sine)
    return SurfaceIntersection.Curves(listOf(Line(origin, unit)))
}

private fun planeCylinder(plane: Plane, cylinder: Cylinder, tolerance: Tolerance): SurfaceIntersection {
    val normal = plane.frame.z
    val axis = cylinder.frame.z
    val alignment = axis dot normal
    val across = axis cross normal
    return when {
        across.length <= tolerance.angular -> {
            val centre = cylinder.frame.origin + axis * (-plane.signedDistance(cylinder.frame.origin) / alignment)
            val frame = Frame(centre, cylinder.frame.x, cylinder.frame.y)
            SurfaceIntersection.Curves(listOf(Circle(frame, cylinder.radius)))
        }

        abs(alignment) <= tolerance.angular -> parallelPlaneCylinder(plane, cylinder, tolerance)

        else -> {
            val centre = cylinder.frame.origin + axis * (-plane.signedDistance(cylinder.frame.origin) / alignment)
            val majorDirection = (axis - normal * alignment).normalized()
            val frame = Frame(centre, majorDirection, normal cross majorDirection)
            SurfaceIntersection.Curves(listOf(Ellipse(frame, cylinder.radius / abs(alignment), cylinder.radius)))
        }
    }
}

private fun parallelPlaneCylinder(plane: Plane, cylinder: Cylinder, tolerance: Tolerance): SurfaceIntersection {
    val axis = cylinder.frame.z
    val distance = plane.signedDistance(cylinder.frame.origin)
    val foot = cylinder.frame.origin - plane.frame.z * distance
    val apart = abs(distance) - cylinder.radius
    if (apart > tolerance.linear) return NO_CURVES
    // A cylinder within rounding of the plane touches it, as cylinders touch (CylindersTouchingAlongALineTest). Further in,
    // under a tolerance loosened for a file's faces, it crosses the plane in two lines as far apart as the root of how far
    // it reaches in: they are one touching line only where they lie within the tolerance of each other, since other
    // faces' cuts find the two lines' ends where they are.
    val half = sqrt(maxOf(0.0, cylinder.radius * cylinder.radius - distance * distance))
    if (apart >= -Tolerance.DEFAULT.linear || half <= tolerance.linear) return touchingAlong(Line(foot, axis))
    val sideways = (axis cross plane.frame.z).normalized()
    return SurfaceIntersection.Curves(listOf(Line(foot + sideways * half, axis), Line(foot - sideways * half, axis)))
}

private fun cylinderCylinder(a: Cylinder, b: Cylinder, tolerance: Tolerance, region: Aabb?): SurfaceIntersection {
    val axis = a.frame.z
    if ((axis cross b.frame.z).length > tolerance.angular) {
        if (region != null && nestedOver(a, b, region, tolerance)) return NO_CURVES
        return crossedCylinders(a, b, tolerance)
    }
    val offset = b.frame.origin - a.frame.origin
    val across = offset - axis * (offset dot axis)
    val apart = across.length
    val sum = a.radius + b.radius
    val difference = abs(a.radius - b.radius)
    return when {
        apart <= tolerance.linear ->
            if (difference <= tolerance.linear) SurfaceIntersection.Coincident else NO_CURVES

        apart > sum + tolerance.linear || apart < difference - tolerance.linear -> NO_CURVES

        else -> parallelCylinderLines(a, b, across, tolerance).let { lines ->
            if (lines.size == 1) touchingAlong(lines.single()) else SurfaceIntersection.Curves(lines)
        }
    }
}

/**
 * Crossed cylinders of one radius whose axes meet mirror each other in both bisecting planes, so meet in two crossing
 * ellipses; any others meet in the branches along the first cylinder's lines.
 */
private fun crossedCylinders(a: Cylinder, b: Cylinder, tolerance: Tolerance): SurfaceIntersection {
    val normal = a.frame.z cross b.frame.z
    val skew = ((b.frame.origin - a.frame.origin) dot normal) / normal.length
    if (abs(skew) > tolerance.linear || abs(a.radius - b.radius) > tolerance.linear) {
        return intersectionOrGap { rulingBranches(a, b, b::quadric, tolerance) }
    }
    val meeting = axesMeeting(a, b)
    val ellipses = listOf(a.frame.z - b.frame.z, a.frame.z + b.frame.z).flatMap { bisector ->
        (planeCylinder(Plane(Frame.fromZ(meeting, bisector)), a, tolerance) as? SurfaceIntersection.Curves)?.curves.orEmpty()
    }
    val across = (a.frame.z cross b.frame.z).normalized() * a.radius
    return SurfaceIntersection.Curves(ellipses, listOf(meeting + across, meeting - across))
}

/** The point where the axes of two cylinders meet; they must meet. */
private fun axesMeeting(a: Cylinder, b: Cylinder): Vec3 {
    val normal = a.frame.z cross b.frame.z
    val along = (((b.frame.origin - a.frame.origin) cross b.frame.z) dot normal) / (normal dot normal)
    return a.frame.origin + a.frame.z * along
}

private fun nestedOver(a: Cylinder, b: Cylinder, region: Aabb, tolerance: Tolerance): Boolean {
    val (inner, outer) = if (a.radius < b.radius) a to b else b to a
    val space = outer.radius - inner.radius - 2 * tolerance.linear
    if (space <= 0.0) return false
    val axis = inner.frame.z
    val middle = inner.frame.origin + axis * ((region.center - inner.frame.origin) dot axis)
    val distance = ((middle - outer.frame.origin) cross outer.frame.z).length
    // Along the inner axis, distance to the outer axis grows at most by the sine of the angle per unit length.
    return distance + (axis cross outer.frame.z).length * (region.size.length / 2) < space
}

private fun parallelCylinderLines(a: Cylinder, b: Cylinder, across: Vec3, tolerance: Tolerance): List<Line> {
    val axis = a.frame.z
    val apart = across.length
    val toward = across / apart
    val along = (apart * apart + a.radius * a.radius - b.radius * b.radius) / (2.0 * apart)
    val squared = a.radius * a.radius - along * along
    val foot = a.frame.origin + toward * along
    // A touch is told by how far apart the surfaces lie, from outside or one inside the other, not by the half-width of
    // where they would cross: that grows as the root of how far one lies into the other.
    val gap = minOf(abs(apart - (a.radius + b.radius)), abs(apart - abs(a.radius - b.radius)))
    if (squared >= 0.0 && squared <= tolerance.linear * tolerance.linear) return listOf(Line(foot, axis))
    // Apart a hair more than touching, the foot lies past the first cylinder by more than the gap: on it instead.
    val onA = a.frame.origin + toward * (if (along < 0.0) -a.radius else a.radius)
    if (gap <= tolerance.linear || squared < 0.0) return listOf(Line(onA, axis))
    val half = sqrt(squared)
    val sideways = axis cross toward
    return listOf(Line(foot + sideways * half, axis), Line(foot - sideways * half, axis))
}

/** Whether [plane] holds the z axis of [frame], a surface of revolution's. */
private fun holdsAxis(plane: Plane, frame: Frame, tolerance: Tolerance): Boolean =
    abs(plane.frame.z dot frame.z) <= tolerance.angular && abs(plane.signedDistance(frame.origin)) <= tolerance.linear

/** Whether [plane] passes through [cone]'s apex. */
private fun throughApex(plane: Plane, cone: Cone, tolerance: Tolerance): Boolean =
    cone.closings().any { abs(plane.signedDistance(it.point)) <= tolerance.linear }

/**
 * A plane through a cone's apex cuts it in none, one or two of its lines, which meet at the apex: exact, where a traced
 * curve cannot pass the apex. A line of the cone runs from the apex along `z + slope·(x cos u + y sin u)`, which lies in
 * the plane where `n·z + slope·(n·x cos u + n·y sin u)` is nothing. A plane that holds the axis cuts two lines either
 * side of it; one that only touches the cone along a line, as a flat chamfer beside a cone's, touches along that line.
 */
private fun apexLines(plane: Plane, cone: Cone, tolerance: Tolerance): SurfaceIntersection {
    val apex = cone.closings().single().point
    val normal = plane.frame.z
    val (x, y, z) = Triple(normal dot cone.frame.x, normal dot cone.frame.y, normal dot cone.frame.z)
    val across = hypot(x, y)
    val cosine = -z / (cone.slope * across)
    val line = { u: Double ->
        Line(apex, (cone.frame.z + (cone.frame.x * cos(u) + cone.frame.y * sin(u)) * cone.slope).normalized())
    }
    val facing = atan2(y, x)
    return when {
        abs(cosine) > 1.0 + tolerance.angular -> NO_CURVES
        // The line it touches along faces the plane exactly, or away from it: an arc cosine of a cosine that is one but
        // for rounding places it only to the square root of that rounding, a ten-millionth of a turn off.
        abs(cosine) >= 1.0 - tolerance.angular -> touchingAlong(line(if (cosine > 0.0) facing else facing + PI))
        else -> SurfaceIntersection.Curves(listOf(1.0, -1.0).map { line(facing + it * acos(cosine)) })
    }
}

/**
 * A plane that holds a torus's axis cuts it in its tube's own circles, one either side of the axis: exact, where a
 * traced curve lies a ten-millionth of a millimetre off the circle an edge there already runs on.
 */
private fun torusAcross(plane: Plane, torus: Torus): SurfaceIntersection {
    val out = (torus.frame.z cross plane.frame.z).normalized()
    return SurfaceIntersection.Curves(
        listOf(out, -out).map { side -> Circle(Frame(torus.frame.origin + side * torus.major, side, torus.frame.z), torus.minor) },
    )
}

/** A plane square to a torus's axis cuts it in up to two circles, one where it touches. */
private fun planeTorus(plane: Plane, torus: Torus, tolerance: Tolerance): SurfaceIntersection {
    val height = (plane.frame.origin - torus.frame.origin) dot torus.frame.z
    val gap = abs(height) - torus.minor
    val circle = { radius: Double -> Circle(Frame(torus.frame.origin + torus.frame.z * height, torus.frame.x, torus.frame.y), radius) }
    return when {
        gap > tolerance.linear -> NO_CURVES
        gap >= -tolerance.linear -> touchingAlong(circle(torus.major))
        else -> {
            val half = sqrt(torus.minor * torus.minor - height * height)
            SurfaceIntersection.Curves(listOf(torus.major - half, torus.major + half).filter { it > tolerance.linear }.map(circle))
        }
    }
}

private fun sharesAxis(cylinder: Cylinder, torus: Torus, tolerance: Tolerance): Boolean =
    (cylinder.frame.z cross torus.frame.z).length <= tolerance.angular &&
        ((torus.frame.origin - cylinder.frame.origin) cross cylinder.frame.z).length <= tolerance.linear

/** A cylinder round a torus's axis cuts its tube in up to two circles, one where it touches, as a fillet round a hole's rim does. */
private fun cylinderTorus(cylinder: Cylinder, torus: Torus, tolerance: Tolerance): SurfaceIntersection {
    val reach = cylinder.radius - torus.major
    val gap = abs(reach) - torus.minor
    val circle = { height: Double ->
        Circle(Frame(torus.frame.origin + torus.frame.z * height, torus.frame.x, torus.frame.y), cylinder.radius)
    }
    return when {
        gap > tolerance.linear -> NO_CURVES
        gap >= -tolerance.linear -> touchingAlong(circle(0.0))
        else -> sqrt(torus.minor * torus.minor - reach * reach).let { SurfaceIntersection.Curves(listOf(circle(-it), circle(it))) }
    }
}

private fun sharesAxis(axis: Frame, torus: Torus, tolerance: Tolerance): Boolean =
    (axis.z cross torus.frame.z).length <= tolerance.angular && ((torus.frame.origin - axis.origin) cross axis.z).length <= tolerance.linear

/**
 * A cone round a torus's axis cuts its tube in up to two circles, one where it touches, as a fillet round a countersink's
 * rim does: in a plane through the axis the cone is a line and the tube a circle.
 */
private fun coneTorus(cone: Cone, torus: Torus, tolerance: Tolerance): SurfaceIntersection {
    // The cone's radius at a height above the torus's middle, the way the torus's axis points.
    val rise = cone.slope * (cone.frame.z dot torus.frame.z)
    val reach = cone.radius + cone.slope * ((torus.frame.origin - cone.frame.origin) dot cone.frame.z) - torus.major
    val steep = 1.0 + rise * rise
    val gap = abs(reach) / sqrt(steep) - torus.minor
    val circle = { height: Double ->
        Circle(Frame(torus.frame.origin + torus.frame.z * height, torus.frame.x, torus.frame.y), torus.major + reach + rise * height)
    }
    val nearest = -rise * reach / steep
    return when {
        gap > tolerance.linear -> NO_CURVES
        gap >= -tolerance.linear -> touchingAlong(circle(nearest))
        else -> (sqrt(steep * torus.minor * torus.minor - reach * reach) / steep).let { half ->
            SurfaceIntersection.Curves(listOf(nearest - half, nearest + half).map(circle).filter { it.radius > tolerance.linear })
        }
    }
}

private fun sharesAxis(a: Torus, b: Torus, tolerance: Tolerance): Boolean = (a.frame.z cross b.frame.z).length <= tolerance.angular &&
    ((b.frame.origin - a.frame.origin) cross a.frame.z).length <= tolerance.linear

/**
 * Two tori round one axis meet in circles round it: in a plane through the axis their tubes are two circles, which
 * cross at up to two points or touch at one, as the fillets round the two rims of a disc do where they meet.
 */
private fun torusTorus(a: Torus, b: Torus, tolerance: Tolerance): SurfaceIntersection {
    val up = (b.frame.origin - a.frame.origin) dot a.frame.z
    val between = Vec2(b.major - a.major, up)
    val apart = between.length
    val circle = { at: Vec2 -> Circle(Frame(a.frame.origin + a.frame.z * at.y, a.frame.x, a.frame.y), a.major + at.x) }
    val outside = apart - (a.minor + b.minor)
    val inside = abs(a.minor - b.minor) - apart
    return when {
        outside > tolerance.linear || inside > tolerance.linear -> NO_CURVES
        outside >= -tolerance.linear -> touchingAlong(circle(between * (a.minor / apart)))
        inside >= -tolerance.linear -> touchingAlong(circle(between * ((if (a.minor > b.minor) a.minor else -a.minor) / apart)))
        else -> {
            val along = (apart * apart + a.minor * a.minor - b.minor * b.minor) / (2 * apart)
            val across = sqrt(a.minor * a.minor - along * along)
            val (ahead, aside) = between * (1 / apart) to Vec2(-between.y, between.x) * (1 / apart)
            val crossings = listOf(ahead * along + aside * across, ahead * along - aside * across)
            SurfaceIntersection.Curves(crossings.filter { a.major + it.x > tolerance.linear }.map(circle))
        }
    }
}

/** Where a sphere meets a torus or a cone whose axis runs through its centre, in closed form; null for any other pair. */
private fun aboutASphereCentre(a: Surface, b: Surface, tolerance: Tolerance): SurfaceIntersection? = when {
    a is Torus && b is Sphere -> aboutASphereCentre(b, a, tolerance)
    a is Cone && b is Sphere -> aboutASphereCentre(b, a, tolerance)
    a is Sphere && b is Torus && throughCentre(b.frame, a, tolerance) -> sphereTorus(a, b, tolerance)
    a is Sphere && b is Cone && throughCentre(b.frame, a, tolerance) -> sphereCone(a, b, tolerance)
    else -> null
}

private fun throughCentre(axis: Frame, sphere: Sphere, tolerance: Tolerance): Boolean =
    ((sphere.frame.origin - axis.origin) cross axis.z).length <= tolerance.linear

/**
 * A sphere and a torus about an axis through its centre meet in circles round it: in a plane through the axis the
 * sphere is a circle about a point of the axis and the tube a circle beside it, which cross at up to two points or touch
 * at one, as a ball seated in a ring's hole does all round.
 */
private fun sphereTorus(sphere: Sphere, torus: Torus, tolerance: Tolerance): SurfaceIntersection {
    // In the plane through the axis: across from the axis, and up it from the torus's middle.
    val centre = Vec2(0.0, (sphere.frame.origin - torus.frame.origin) dot torus.frame.z)
    val between = Vec2(torus.major, 0.0) - centre
    val apart = between.length
    val circle = { at: Vec2 -> Circle(Frame(torus.frame.origin + torus.frame.z * at.y, torus.frame.x, torus.frame.y), at.x) }
    val outside = apart - (sphere.radius + torus.minor)
    val inside = abs(sphere.radius - torus.minor) - apart
    return when {
        outside > tolerance.linear || inside > tolerance.linear -> NO_CURVES
        outside >= -tolerance.linear -> touchingAlong(circle(centre + between * (sphere.radius / apart)))
        inside >= -tolerance.linear ->
            touchingAlong(circle(centre + between * ((if (sphere.radius > torus.minor) sphere.radius else -sphere.radius) / apart)))
        else -> {
            val along = (apart * apart + sphere.radius * sphere.radius - torus.minor * torus.minor) / (2 * apart)
            val across = sqrt(sphere.radius * sphere.radius - along * along)
            val (ahead, aside) = between * (1 / apart) to Vec2(-between.y, between.x) * (1 / apart)
            val crossings = listOf(ahead * along + aside * across, ahead * along - aside * across).map { centre + it }
            SurfaceIntersection.Curves(crossings.filter { it.x > tolerance.linear }.map(circle))
        }
    }
}

/**
 * A sphere and a cone about an axis through its centre meet in circles round it, where the cone's radius at a height
 * and the sphere's agree: `(r + s·h)² + (h − c)² = R²`, r and s the cone's radius and slope, c the centre's height on
 * the cone's axis and R the sphere's radius. A double root is a circle the two touch along. A root where the cone is no
 * wider than a point is its apex on the sphere, which no curve passes through.
 */
private fun sphereCone(sphere: Sphere, cone: Cone, tolerance: Tolerance): SurfaceIntersection {
    val c = (sphere.frame.origin - cone.frame.origin) dot cone.frame.z
    val (r, s) = cone.radius to cone.slope
    val steep = 1 + s * s
    val half = r * s - c
    val discriminant = half * half - steep * (r * r + c * c - sphere.radius * sphere.radius)
    // How far the cone's sides pass from the sphere's centre, past the sphere's radius, and the height they pass nearest it.
    val gap = abs(s * c + r) / sqrt(steep) - sphere.radius
    val nearest = -half / steep
    return when {
        gap > tolerance.linear -> NO_CURVES
        gap >= -tolerance.linear -> touchingAlong(listOfNotNull(circleOf(cone, nearest, tolerance)))
        else -> sqrt(maxOf(discriminant, 0.0)).let { root ->
            SurfaceIntersection.Curves(listOf(nearest - root / steep, nearest + root / steep).mapNotNull { circleOf(cone, it, tolerance) })
        }
    }
}

/**
 * Two cones about different axes with one apex meet only in lines through it, each a line of both: a direction whose
 * angle to each axis is that cone's half angle, or its complement to a half turn for the cone's other nappe. In the
 * frame of the two axes a and b and their normal, such a direction d has `d·a = p` and `d·b = q`, which fix its part in
 * the axes' plane; what is left of its length lies along the normal, either way, and where nothing is left the two touch
 * along the one line. Null for any other pair.
 */
private fun fromOneApex(a: Surface, b: Surface, tolerance: Tolerance): SurfaceIntersection? {
    if (a !is Cone || b !is Cone || sharesAxis(a.frame, b.frame, tolerance)) return null
    val apex = a.closings().singleOrNull()?.point ?: return null
    if (b.closings().singleOrNull()?.point?.let { it.distanceTo(apex) <= tolerance.linear } != true) return null
    val (x, y) = a.frame.z to b.frame.z
    val cosine = x dot y
    val normal = (x cross y).normalized()
    val square = 1.0 - cosine * cosine
    val half = { cone: Cone -> 1.0 / sqrt(1.0 + cone.slope * cone.slope) }
    val lines = listOf(1.0, -1.0).map { side ->
        val (p, q) = half(a) to side * half(b)
        val inPlane = x * ((p - q * cosine) / square) + y * ((q - p * cosine) / square)
        inPlane to 1.0 - (inPlane dot inPlane)
    }
    // How far each pair of lines lies from meeting, as an angle: the part along the normal they would share.
    val touching = lines.filter { (_, left) ->
        abs(left) <= tolerance.angular * tolerance.angular
    }.map { Line(apex, it.first.normalized()) }
    val crossing = lines.filter { (_, left) -> left > tolerance.angular * tolerance.angular }.flatMap { (inPlane, left) ->
        listOf(1.0, -1.0).map { Line(apex, (inPlane + normal * (it * sqrt(left))).normalized()) }
    }
    return SurfaceIntersection.Curves(touching + crossing, touching = touching)
}

/**
 * Where a cone meets a cylinder or another cone that it touches along one of its lines, as a bevel gear's back cone
 * touches its mate's: that line, and a conic. The line runs through the cone's apex, so the apex lies on the other
 * quadric, and along the cone's line at angle θ from the apex, at `t` times its direction d(θ), the other's value is
 * `2 t β(θ) + t² a(θ)`: β a harmonic of degree one, a of degree two. The line they touch along is where both have
 * double zeros, there being no other way the surfaces can lie on each other along a line without crossing, and with
 * them taken out, `β = c (1 - cos φ)` and `a = (1 - cos φ) h(φ)` from the line's angle, the rest of the curve is
 * `t = -2 c / h(φ)`. Its points X have `n·(X - apex) = -2 c` for the n with `n·d(θ) = h(φ)`: they are where that plane
 * meets the cone, worked as any plane's meeting with a cone is. The two touch along the line within the resolution,
 * not exactly, as a file's do: β and a are taken as the nearest harmonics with double zeros there. At a transverse crossing
 * through the tip, [ConeLines] instead keeps the full quotient as a rational spline within reach of [region].
 *
 * Constant work, where the curve was traced cell by cell along the line they touch on until refused.
 */
private fun throughAConeApex(a: Surface, b: Surface, tolerance: Tolerance, region: Aabb?, going: () -> Boolean): SurfaceIntersection? {
    if (region == null) return null
    val other = { cone: Surface, with: Surface -> (cone as? Cone)?.takeIf { with is Cone || with is Cylinder } }
    return other(a, b)?.let { fromConeTip(it, b, tolerance, region, going) }
        ?: other(b, a)?.let { fromConeTip(it, a, tolerance, region, going) }
}

private fun fromConeTip(cone: Cone, other: Surface, tolerance: Tolerance, region: Aabb, going: () -> Boolean): SurfaceIntersection? {
    val lines = generators(cone, other, tolerance) ?: return null
    val touched = lineTouched(lines, other, tolerance, region) ?: return lines.crossing(other, region, tolerance)
    val (apex, d, line) = Triple(touched.apex, touched.direction, touched.angle)
    val (c, h) = doubledAt(touched.beta.from(line), touched.along.from(line)) ?: return null
    // h from the line's angle, as θ measures it.
    val (x, y, z) = Triple(cone.frame.x, cone.frame.y, cone.frame.z)
    val (hc, hs) = cos(line) to sin(line)
    val normal = z * h.c0 + x * ((h.c1 * hc - h.s1 * hs) / cone.slope) + y * ((h.c1 * hs + h.s1 * hc) / cone.slope)
    val rest = normal.takeIf { it.length > tolerance.angular }
        ?.let { Plane(Frame.fromZ(apex - it * (2 * c / (it dot it)), it.normalized())) }
        ?.let { withPlane(it, cone, tolerance, region, going) as? SurfaceIntersection.Curves }
        ?: return null
    // The conic lies on the cone's nappe, and on the other quadric, but where that is a cone, maybe on its other nappe:
    // a stretch of the conic is on one nappe of it all along, or it would run through its apex, which is on the line.
    val onOther = { curve: Curve -> abs(other.signedDistance(somePointOf(curve))) <= tolerance.linear }
    val touching = Line(apex, d.normalized())
    val crossing = (-2 * c / h(0.0)).takeIf { it.isFinite() }?.let { apex + d * it }
    return SurfaceIntersection.Curves(
        listOf(touching) + rest.curves.filter(onOther),
        rest.crossings + listOfNotNull(crossing),
        listOf(touching) + rest.touching.filter(onOther),
    )
}

/**
 * The line of a cone from its [apex] at [angle], along [direction], that another surface touches all along, with the
 * other's harmonics along the cone's lines: [beta] and [along], as β and a.
 */
private class LineTouched(val apex: Vec3, val angle: Double, val direction: Vec3, val beta: Harmonic, val along: Harmonic)

/** The equation of [other] on the lines of [cone], when its apex lies on [other]. */
private fun generators(cone: Cone, other: Surface, tolerance: Tolerance): ConeLines? {
    val slope = cone.slope
    val (x, y, z) = Triple(cone.frame.x, cone.frame.y, cone.frame.z)
    val apex = cone.frame.origin - z * (cone.radius / slope)
    val quadric = when (other) {
        is Cone -> other.quadric(apex)
        is Cylinder -> other.quadric(apex)
        else -> null
    }
    if (quadric == null || abs(slope) <= tolerance.angular || abs(other.signedDistance(apex)) > tolerance.linear) return null
    val beta = Harmonic(quadric.b dot z, slope * (quadric.b dot x), slope * (quadric.b dot y))
    val (mx, my, mz) = Triple(quadric.m(x), quadric.m(y), quadric.m(z))
    val square = slope * slope
    val along = Harmonic(
        (z dot mz) + square * ((x dot mx) + (y dot my)) / 2,
        2 * slope * (z dot mx),
        2 * slope * (z dot my),
        square * ((x dot mx) - (y dot my)) / 2,
        square * (x dot my),
    )
    return ConeLines(cone, apex, quadric, beta, along)
}

private fun lineTouched(lines: ConeLines, other: Surface, tolerance: Tolerance, region: Aabb): LineTouched? {
    val (apex, beta, along) = Triple(lines.apex, lines.beta, lines.along)
    val cone = lines.cone
    val slope = cone.slope
    val (x, y, z) = Triple(cone.frame.x, cone.frame.y, cone.frame.z)
    // The line they touch along is where β comes nearest zero: at its least or its greatest.
    val swing = hypot(beta.c1, beta.s1)
    val turn = atan2(beta.s1, beta.c1)
    val line = if (abs(beta.c0 + swing) <= abs(beta.c0 - swing)) turn else turn + PI
    val d = z + (x * cos(line) + y * sin(line)) * slope
    val far = { low: Double, high: Double, at: Double -> maxOf(abs(low - at), abs(high - at)) }
    val farthest =
        Vec3(far(region.minX, region.maxX, apex.x), far(region.minY, region.maxY, apex.y), far(region.minZ, region.maxZ, apex.z))
    val reach = farthest.length / d.length
    // The stretch of the line on both surfaces as they are, each cone one nappe: past its apex the line runs on the
    // other, which is no part of it.
    val touches = stretchOn(other, apex, d, if (slope > 0.0) 0.0..reach else -reach..0.0)?.let { (from, to) ->
        val vertex = (-beta(line) / along(line)).takeIf { it.isFinite() && it > from && it < to }
        val lies = (listOf(from, to) + listOfNotNull(vertex)).all { abs(other.signedDistance(apex + d * it)) <= tolerance.linear }
        // Each cone's normal is the same all along each of its lines, a cylinder's too: the two touch all along it or nowhere.
        val middle = apex + d * ((from + to) / 2)
        lies && (cone.gradient(middle).normalized() cross other.gradient(middle).normalized()).length <= tolerance.angular
    }
    return LineTouched(apex, line, d, beta, along).takeIf { touches == true }
}

/**
 * The parameters from [start] along [direction], within [span], where the line lies on [surface] as it is: a cone's
 * own nappe, where it is as wide as its radius grows to, or the whole of a cylinder's. Null where none is.
 */
private fun stretchOn(surface: Surface, start: Vec3, direction: Vec3, span: ClosedFloatingPointRange<Double>): Pair<Double, Double>? {
    val (from, to) = when (surface) {
        is Cone -> {
            // The cone's radius along the line, `r + s h`, is linear in the parameter: it is positive on one side of a zero.
            val width = surface.radius + surface.slope * ((start - surface.frame.origin) dot surface.frame.z)
            val growth = surface.slope * (direction dot surface.frame.z)
            val zero = -width / growth
            when {
                growth > 0.0 -> maxOf(span.start, zero) to span.endInclusive
                growth < 0.0 -> span.start to minOf(span.endInclusive, zero)
                width > 0.0 -> span.start to span.endInclusive
                else -> return null
            }
        }
        else -> span.start to span.endInclusive
    }
    return if (from < to) from to to else null
}

/** A point of [curve] away from its ends. */
private fun somePointOf(curve: Curve): Vec3 = when (curve) {
    is IntersectionCurve -> curve.point(curve.knots.last() / 2)
    else -> curve.point(0.0)
}

/**
 * The nearest of degree-one [beta] and degree-two [along], over a turn, with a double zero at angle zero: `c (1 - cos φ)`
 * and `(1 - cos φ) h(φ)`, as c and h. Null where nothing is left of either, as where the surfaces are one.
 */
private fun doubledAt(beta: Harmonic, along: Harmonic): Pair<Double, Harmonic>? {
    // Each step takes off the least, by the mean square over a turn, that meets one condition: no value at zero, and for
    // the degree-two harmonic no slope there either. A constant's square over a turn is twice a cosine's, so it takes
    // half as large a share of each correction.
    val share = 1.0 / 2
    val c = beta.c0 - (beta.c0 + beta.c1) * share / (share + 1)
    val level = along.c0 + along.c1 + along.c2
    val slope = along.s1 + 2 * along.s2
    val (a0, a2) = along.c0 - level * share / (share + 2) to along.c2 - level / (share + 2)
    val b2 = along.s2 - 2 * slope / (1 + 2 * 2)
    val h = Harmonic(a0 - a2, -2 * a2, -2 * b2)
    return if (c == 0.0 || h == Harmonic(0.0)) null else c to h
}

/** Whether two surfaces of revolution turn about one axis, either way along it. */
private fun sharesAxis(a: Frame, b: Frame, tolerance: Tolerance): Boolean =
    (a.z cross b.z).length <= tolerance.angular && ((b.origin - a.origin) cross a.z).length <= tolerance.linear

/** The circle of [cone] at [height] along its axis; none where it is no wider than a point there. */
private fun circleOf(cone: Cone, height: Double, tolerance: Tolerance): Circle? {
    val radius = abs(cone.radius + cone.slope * height)
    return if (radius <=
        tolerance.linear
    ) {
        null
    } else {
        Circle(Frame(cone.frame.origin + cone.frame.z * height, cone.frame.x, cone.frame.y), radius)
    }
}

/**
 * A cone and a cylinder about its axis meet in a circle on each side of the cone's apex, where the cone is as wide as
 * the cylinder. A cone that does not widen is a cylinder itself: the same one, or one that meets the other nowhere.
 */
private fun coneCylinder(cone: Cone, cylinder: Cylinder, tolerance: Tolerance): SurfaceIntersection {
    if (abs(cone.slope) <= tolerance.angular) {
        return if (abs(abs(cone.radius) - cylinder.radius) <= tolerance.linear) SurfaceIntersection.Coincident else NO_CURVES
    }
    val heights = listOf(cylinder.radius, -cylinder.radius).map { (it - cone.radius) / cone.slope }
    return SurfaceIntersection.Curves(heights.mapNotNull { circleOf(cone, it, tolerance) })
}

/**
 * Two cones about one axis meet in circles, where they are as wide as each other: one where each widens the way the
 * other does there, and one where they widen opposite ways. Cones of one slope with their apexes apart meet in the one
 * circle between the apexes only; with one apex they are the same cone.
 */
private fun coneCone(a: Cone, b: Cone, tolerance: Tolerance): SurfaceIntersection {
    // The second cone's radius as the first measures height: along the first's axis, from the first's origin.
    val turned = if ((a.frame.z dot b.frame.z) > 0.0) 1.0 else -1.0
    val slope = b.slope * turned
    val radius = b.radius - slope * ((b.frame.origin - a.frame.origin) dot a.frame.z)
    val circles = listOf(1.0, -1.0).mapNotNull { sign ->
        val (steeper, wider) = a.slope - sign * slope to sign * radius - a.radius
        when {
            abs(steeper) > tolerance.angular -> circleOf(a, wider / steeper, tolerance)
            abs(wider) <= tolerance.linear -> return SurfaceIntersection.Coincident
            else -> null
        }
    }
    return SurfaceIntersection.Curves(circles)
}

/**
 * A plane slanted to a cone's axis, steeper than its sides and clear of its apex, cuts it in an ellipse, or misses it
 * where it crosses the other nappe the cone's radius does not run on to. In the plane, from the apex's foot on it, with
 * u along the axis's lean in the plane and v across it, a point lies on the cone where `|d|² = (1 + slope²)·h²`, d
 * running from the apex and h its height along the axis: `(1 − k·a²)·u² − 2·k·a·c·t·u + v² + t²·(1 − k·c²) = 0`, with
 * `k = 1 + slope²`, a and c the axis's share in the plane and along its normal, and t the apex's height off the plane.
 * Null where the plane lies as steep as the sides or shallower: a parabola or a hyperbola, which are traced.
 */
private fun coneEllipse(plane: Plane, cone: Cone, tolerance: Tolerance): SurfaceIntersection? {
    if (abs(cone.slope) <= tolerance.angular) return null
    val apex = cone.frame.origin - cone.frame.z * (cone.radius / cone.slope)
    val n = plane.frame.z
    val (lean, c) = (cone.frame.z - n * (cone.frame.z dot n)) to (cone.frame.z dot n)
    val a = lean.length
    val k = 1.0 + cone.slope * cone.slope
    val steep = 1.0 - k * a * a
    if (steep <= tolerance.angular) return null
    val (across, along) = lean.normalized().let { it to (n cross it) }
    val t = -plane.signedDistance(apex)
    val u = k * a * c * t / steep
    val f = steep * u * u - t * t * (1.0 - k * c * c)
    // The ellipse's middle, as each of its points, stands at a height along the axis of the side the cone's radius runs on.
    if (f <= tolerance.linear * tolerance.linear || (t * c + u * a) * cone.slope <= 0.0) return NO_CURVES
    val centre = apex + n * t + across * u
    return SurfaceIntersection.Curves(listOf(Ellipse(Frame(centre, across, along), sqrt(f / steep), sqrt(f))))
}

/**
 * A plane slanted to a cone's axis as steeply as its sides, clear of its apex, cuts it in a parabola, as a top drafted
 * as much as a slot's end beside it pulled far: with [coneEllipse]'s u, v, k, a, c and t, `u = (v² + g) / 2b`, with
 * `b = k·a·c·t` and `g = t²·(1 − k·c²)`, where the plane's `1 − k·a²` is nought. As near nought as the angles are known,
 * what is left of it moves the curve no further than the tolerance across [region]: none of its points there lies
 * farther than its farthest corner from the apex's foot on the plane. Laid from v = −w to w, the two ends' tangents
 * meeting at v = 0. Null where the plane is steeper or shallower than that, or cuts the nappe the cone does not run on to.
 */
private fun coneParabola(plane: Plane, cone: Cone, tolerance: Tolerance, region: Aabb): SurfaceIntersection? {
    if (abs(cone.slope) <= tolerance.angular) return null
    val apex = cone.frame.origin - cone.frame.z * (cone.radius / cone.slope)
    val n = plane.frame.z
    val (lean, c) = (cone.frame.z - n * (cone.frame.z dot n)) to (cone.frame.z dot n)
    val a = lean.length
    val k = 1.0 + cone.slope * cone.slope
    val steep = 1.0 - k * a * a
    val t = -plane.signedDistance(apex)
    val b = k * a * c * t
    val g = t * t * (1.0 - k * c * c)
    val foot = apex + n * t
    val reach = region.corners.maxOf { it.distanceTo(foot) }
    // u reaches as far as the region does where v² + g = 2·b·u; v itself no further than the region.
    val wide = minOf(reach, sqrt(maxOf(2.0 * abs(b) * reach - g, 0.0))) + tolerance.linear
    val u = { v: Double -> (v * v + g) / (2.0 * b) }
    val near = abs(steep) <= tolerance.angular && b != 0.0 && abs(steep) * u(wide) * u(wide) <= tolerance.linear * 2.0 * abs(b)
    if (!near || a <= tolerance.angular || (t * c + u(0.0) * a) * cone.slope <= 0.0) return null
    val (across, along) = lean.normalized().let { it to (n cross it) }
    val point = { uu: Double, v: Double -> foot + across * uu + along * v }
    return SurfaceIntersection.Curves(listOf(Parabola(point(u(wide), -wide), point(u(wide) - wide * wide / b, 0.0), point(u(wide), wide))))
}

/** A plane square to a cone's axis cuts it in a circle. */
private fun planeCone(plane: Plane, cone: Cone, tolerance: Tolerance): SurfaceIntersection {
    val height = (plane.frame.origin - cone.frame.origin) dot cone.frame.z
    val radius = cone.radius + cone.slope * height
    if (radius <= tolerance.linear) return NO_CURVES
    return SurfaceIntersection.Curves(listOf(Circle(Frame(cone.frame.origin + cone.frame.z * height, cone.frame.x, cone.frame.y), radius)))
}

/** The plane and smooth single-piece B-spline from [a] and [b], or null for any other pair. */
private fun planeAndSmoothSpline(a: Surface, b: Surface): Pair<Plane, BSplineSurface>? = when {
    a is Plane && b is BSplineSurface -> a to b
    b is Plane && a is BSplineSurface -> b to a
    else -> null
}?.takeIf { (_, spline) -> smoothPieces(spline).size == 1 }

/**
 * Branches leaving an interior saddle where a plane and a smooth B-spline touch within [region]; null where no such
 * tangent saddle lies on the plane.
 */
private fun saddleBranches(a: Surface, b: Surface, tolerance: Tolerance, region: Aabb, wanted: Wanted?): SurfaceIntersection.Curves? =
    planeAndSmoothSpline(a, b)?.let { (plane, spline) ->
        val seeds = saddleSeeds(spline, wanted?.follow?.stops.orEmpty())
        val saddle = seeds.firstNotNullOfOrNull { interiorSaddle(plane, spline, it, tolerance) }
            ?.takeIf { region.contains(it, tolerance.linear) }
        val touch = saddle?.let { Touch(a, b, it) }?.takeIf { it.directions.size >= 2 }
        val branches = touch?.let { (outcomeOf { touchingBranches(Meeting(a, b), listOf(it), region) } as? Outcome.Done)?.value }
        branches?.takeIf { it.isNotEmpty() }?.let { SurfaceIntersection.Curves(it, crossings = listOf(saddle)) }
    }

private fun saddleSeeds(spline: BSplineSurface, stops: List<Vec3>): List<Vec2> = buildList {
    if (stops.isNotEmpty()) {
        val uvs = stops.map(spline::parameters)
        add(Vec2(uvs.sumOf { it.x } / uvs.size, uvs.sumOf { it.y } / uvs.size))
    }
    add(Vec2((spline.spanU.start + spline.spanU.endInclusive) / 2.0, (spline.spanV.start + spline.spanV.endInclusive) / 2.0))
}

/**
 * Where a plane grazes a B-spline at an interior saddle within [tolerance] so [beside] would return no curves, yet the
 * face already holds at least two distinct exact crossing stops on its boundary: follows the saddle's branches and keeps
 * those closing the crossing stops so adjacent cuts do not terminate inside the plane.
 */
private fun grazingSaddle(a: Surface, b: Surface, tolerance: Tolerance, region: Aabb, wanted: Wanted?): SurfaceIntersection.Curves? {
    val stops = wanted?.follow?.stops ?: return null
    val (plane, spline) = planeAndSmoothSpline(a, b) ?: return null
    val exact = minOf(tolerance.linear, Tolerance.DEFAULT.linear)
    val crossing = stops.filter { abs(plane.signedDistance(it)) <= exact && abs(spline.signedDistance(it)) <= exact }
    val parted = crossing.size >= 2 && crossing.maxOf { p -> crossing.maxOf { q -> p.distanceTo(q) } } > tolerance.linear
    val all = if (parted) saddleBranches(a, b, tolerance, region, wanted) else null
    val kept = all?.curves?.filter { curve -> crossing.any { s -> curve.point(curve.parameter(s)).distanceTo(s) <= tolerance.linear } }
    return kept?.takeIf { it.size >= 2 && it.size % 2 == 0 }?.let { SurfaceIntersection.Curves(it, crossings = all.crossings) }
}

/**
 * An interior tangent point where [plane] meets [spline] with vanishing gradient of the plane height along the spline,
 * found by Newton steps from [seed]; null where no stationary point lies on the plane within [tolerance].
 */
private fun interiorSaddle(plane: Plane, spline: BSplineSurface, seed: Vec2, tolerance: Tolerance): Vec3? {
    val (u0, u1) = spline.spanU.start to spline.spanU.endInclusive
    val (v0, v1) = spline.spanV.start to spline.spanV.endInclusive
    val z = plane.frame.z
    var u = seed.x.coerceIn(u0, u1)
    var v = seed.y.coerceIn(v0, v1)
    var prevNorm = Double.POSITIVE_INFINITY
    while (true) {
        val at = spline.curved(Vec2(u, v))
        val fu = at.du dot z
        val fv = at.dv dot z
        val norm = hypot(fu, fv)
        val step = if (norm.isFinite()) saddleStep(at, z, fu, fv) else null
        if (step == null) break
        val nextU = (u - step.x).coerceIn(u0, u1)
        val nextV = (v - step.y).coerceIn(v0, v1)
        val settled = abs(nextU - u) <= maxOf(abs(u).ulp, (u1 - u0) * Tolerance.DEFAULT.angular) &&
            abs(nextV - v) <= maxOf(abs(v).ulp, (v1 - v0) * Tolerance.DEFAULT.angular)
        u = nextU
        v = nextV
        if (settled || norm >= prevNorm) break
        prevNorm = norm
    }
    val uv = Vec2(u, v)
    val point = spline.point(uv)
    val parallel = (spline.normal(uv) cross z).length <= tolerance.angular
    return point.takeIf { abs(plane.signedDistance(it)) <= tolerance.linear && parallel }
}

private fun saddleStep(at: BSplineSurface.Curved, z: Vec3, fu: Double, fv: Double): Vec2? {
    val fuu = at.duu dot z
    val fuv = at.duv dot z
    val fvv = at.dvv dot z
    val det = fuu * fvv - fuv * fuv
    if (det == 0.0) return null
    val du = (fvv * fu - fuv * fv) / det
    val dv = (-fuv * fu + fuu * fv) / det
    return Vec2(du, dv).takeIf { du.isFinite() && dv.isFinite() }
}
