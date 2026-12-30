package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Where [a] and [b] meet within [region], as [intersect] finds it, where the one curve wanted runs through every point
 * of [through], as a blend's cap does through its two ends. Every pair is met as [intersect] meets it, in closed form
 * where it has one; a pair that would be traced is followed from the first point alone, with no search of the region
 * for every branch ([branchThrough]). A branch that cannot be followed, as one lost on the way, is searched for, unless
 * [missed], told whether it was lost, gives what to take instead or fails. Where only the [shortWay] from the first of
 * two points to the second is wanted, no more than that is followed where it can be ([branchBetween]).
 */
internal fun meetingThrough(
    a: Surface,
    b: Surface,
    tolerance: Tolerance,
    region: Aabb,
    through: List<Vec3>,
    shortWay: Boolean = false,
    missed: ((lost: Boolean) -> SurfaceIntersection.Curves?)? = null,
): SurfaceIntersection {
    val whole = Meet(a, b, tolerance, region, null)
    remembered(whole)?.let { return it }
    val key = Through(through, missed != null, shortWay)
    val followed = TracingWork.followedThrough
    var instead = false
    val otherwise = { lost: Boolean ->
        instead = missed != null
        missed?.invoke(lost).also { if (it == null) instead = false }
    }
    return intersect(
        Meet(a, b, tolerance, region, null, key),
        Wanted(key, {
            false
        }, through = through, shortWay = shortWay, missed = otherwise),
    ) { true }.also {
        // Not followed, nor anything taken instead, it is the whole meeting, as asked of the region alone.
        if (TracingWork.followedThrough == followed && !instead) remember(whole, it)
    }
}

/**
 * The points a curve wanted runs through, as a value: a meeting asked through them is not the one asked of its whole
 * region, nor one that may take something [instead] of it, nor one of the [shortWay] between them alone.
 */
private data class Through(val points: List<Vec3>, val instead: Boolean, val shortWay: Boolean)

/**
 * The branch where [a] and [b] meet that runs through every point of [through], followed through [region] from the
 * first. Null where the two do not cross at each point and all along the branch, or the branch followed misses a point:
 * the region is then searched. Between two ends where the surfaces cross steeply at one only ([towardShallowEnd]) the
 * branch is followed from that one. [onLost] is told where the branch from one of the points was lost on the way.
 */
internal fun branchThrough(
    a: Surface,
    b: Surface,
    tolerance: Tolerance,
    region: Aabb,
    through: List<Vec3>,
    onLost: () -> Unit = {},
): SurfaceIntersection.Curves? {
    val followed = { follow: () -> IntersectionCurve? -> outcomeOf(follow).also { if (it is Outcome.Failed) onLost() }.orNull() }
    val meeting = Meeting(a, b)
    val crossing = { p: Vec3 -> meeting.unitSine(p) >= CROSSING }
    val steep = through.filter(crossing)
    // Followed as far past a border as the points it runs through lie, as a cap's end on a face's surface carried on past it.
    val past = through.maxOfOrNull { maxOf(a.beyond(it), b.beyond(it)) } ?: 0.0
    val branch = if (steep.size == through.size) {
        through.firstOrNull()?.let { followed { branchNear(a, b, it, region, past = past) } }?.takeIf { found ->
            // A branch along which the two come to touch is told apart from the crossing ones only by a search.
            through.all { found.trace.passes(it, found.errorBound + tolerance.linear) } && found.trace.points.all(crossing)
        }
    } else {
        val shallow = through.singleOrNull { !crossing(it) }
        steep.singleOrNull()?.takeIf { through.size == 2 && shallow != null }?.let {
            followed { towardShallowEnd(meeting, it, checkNotNull(shallow), tolerance, past) }
        }
    } ?: return null
    TracingWork.followedThrough++
    return SurfaceIntersection.Curves(listOf(branch))
}

/**
 * The branch where [a] and [b] meet that joins [ends], where the two cross steeply at one of them alone, followed from
 * that one. One branch runs through a point the two cross at, so where it goes elsewhere none joins the two and the list
 * is empty. Null where they cross steeply at both or neither, and where the other end settles onto no point of a curve or
 * the branch is lost on the way, which say nothing of where it goes.
 */
internal fun branchFromSteepEnd(a: Surface, b: Surface, tolerance: Tolerance, region: Aabb, ends: Pair<Vec3, Vec3>): List<Curve>? {
    val meeting = Meeting(a, b)
    val shallow = ends.toList().singleOrNull { meeting.unitSine(it) < CROSSING }
    if (shallow == null || meeting.offCurve(shallow) == null) return null
    var lost = false
    val joining = branchThrough(a, b, tolerance, region, ends.toList()) { lost = true }
    return joining?.curves ?: emptyList<Curve>().takeIf { !lost }
}

/**
 * How far [p] lies off the curve where the meeting's surfaces meet, or null where no point of it is settled on from
 * there. A point off one of them by little lies far off the curve where the two cross at a shallow angle.
 */
internal fun Meeting.offCurve(p: Vec3): Double? = outcomeOf { nearest(p) }.orNull()?.distanceTo(p)

/** The sine of the angle the unit normals of the meeting's surfaces make at [p]. */
internal fun Meeting.unitSine(p: Vec3): Double {
    val ga = first.gradient(p)
    val gb = second.gradient(p)
    val la = ga.length
    val lb = gb.length
    require(la > 0.0 && lb > 0.0) { "a zero vector has no direction" }
    val cx = ga.y * gb.z - ga.z * gb.y
    val cy = ga.z * gb.x - ga.x * gb.z
    val cz = ga.x * gb.y - ga.y * gb.x
    return sqrt(cx * cx + cy * cy + cz * cz) / (la * lb)
}

/**
 * The stretch of the branch where [a] and [b] meet that runs from the first of [ends] to the second the way that heads
 * for it, walked no further: beyond them the branch may run on many times as far, past the surfaces' borders, or come
 * to touch. For ends less than half a turn apart, as the two contacts of a blend are: on a closed branch the other way
 * round is not told of. Null where the two do not cross steeply at each end and all along, where that way turns back
 * before it reaches the second end, and where it sets out square to it, when the other way round may as well be meant.
 */
internal fun branchBetween(a: Surface, b: Surface, tolerance: Tolerance, ends: Pair<Vec3, Vec3>): IntersectionCurve? {
    val meeting = Meeting(a, b)
    val crossing = { p: Vec3 -> meeting.unitSine(p) >= CROSSING }
    val (from, to) = ends
    val apart = from.distanceTo(to) > tolerance.linear && crossing(from) && crossing(to)
    if (!apart) return null
    val tangent = meeting.tangentAt(from, a.gradient(from) cross b.gradient(from))
    if (abs(tangent.normalized() dot (to - from).normalized()) <= tolerance.angular) return null
    val past = maxOf(a.beyond(from), b.beyond(from), a.beyond(to), b.beyond(to))
    val stretch = outcomeOf { towardShallowEnd(meeting, from, to, tolerance, past) }.orNull()
    return stretch?.takeIf { it.trace.points.all(crossing) }?.also { TracingWork.followedThrough++ }
}

/**
 * The branch from [from], where the surfaces cross steeply, to [to], where they cross at a shallow angle, as a blend's
 * cap does where the face it ends on runs on from one of the blend's faces all but smoothly. It is walked from [from]
 * the way that heads for [to] until it passes it or turns back, held to the box of the two grown by the way between
 * them, and followed as far [past] a border as they lie. None is found where it misses the point of the curve [to]
 * settles on. No step is taken the other way from [from], off the stretch between them, where the branch need not be
 * followable at all, as a fillet's pipe folds off its arc.
 */
private fun towardShallowEnd(meeting: Meeting, from: Vec3, to: Vec3, tolerance: Tolerance, past: Double): IntersectionCurve? {
    val chord = to - from
    val tangent = meeting.tangentAt(from, meeting.first.gradient(from) cross meeting.second.gradient(from))
    val heading = if ((tangent dot chord) >= 0.0) tangent else -tangent
    // The end settled onto both surfaces: the walk must come through that point of the branch, or end at it where the
    // surfaces touch there rather than cross, as a cap where the face it ends on runs on from the blend's face. Where
    // they touch no step settles a point onto both, and an end already on both stands.
    val on = { p: Vec3 ->
        abs(meeting.first.signedDistance(p)) <= tolerance.linear && abs(meeting.second.signedDistance(p)) <= tolerance.linear
    }
    val settled = meeting.nearest(to) ?: to.takeIf(on) ?: return null
    // A walk that turns back from [to] before it passes it, as round a loop short of a point the surfaces do not quite
    // reach together, does not run there.
    var last = from
    var back = false
    // Its margins follow the way it goes, not the whole region's size; a branch bulging further is searched for.
    val around = Aabb(from, from).including(to).grown(chord.length)
    val walked = Marcher(meeting, around, listOf(settled), past, past).walkOut(from, heading) { at ->
        back = ((at - last) dot chord) < 0.0
        last = at
        back || ((at - to) dot chord) >= 0.0
    }
    // One that cannot take a step, as where the surfaces turn out to touch at its start, runs nowhere.
    if (back || walked.points.size < 2) return null
    val points = walked.points
    // At a point the walk arrived at the surfaces' normals do not say which way the curve runs: the walk that came to it does.
    val tangents = walked.arrived?.let { meeting.tangents(points, false, upTo = points.lastIndex) + it } ?: meeting.tangents(points, false)
    val curve = IntersectionCurve(meeting.first, meeting.second, Trace(points, tangents, false, walked.bends))
    return curve.takeIf {
        walked.arrived != null || (((points.last() - to) dot chord) >= 0.0 && it.trace.passes(settled, it.errorBound + tolerance.linear))
    }
}

/**
 * The stretch of the branch through [middle], a point where [a] and [b] cross, that runs to both [ends], walked each way
 * from there no further than past the end: beyond it the two may come to touch, as two tubes side by side do, and a
 * search of a region that holds such a point covers it in the smallest cells there are. Null where the two do not cross
 * at every point walked, where the ends do not lie to either side of [middle], and where the walk misses one of them.
 */
internal fun branchAcross(a: Surface, b: Surface, tolerance: Tolerance, middle: Vec3, ends: Pair<Vec3, Vec3>): IntersectionCurve? {
    val meeting = Meeting(a, b)
    val crossing = { p: Vec3 -> meeting.unitSine(p) >= CROSSING }
    val seed = meeting.takeIf { listOf(ends.first, middle, ends.second).all(crossing) }?.nearest(middle) ?: return null
    val past = ends.toList().maxOf { maxOf(a.beyond(it), b.beyond(it)) }
    val walked = outcomeOf { ends.toList().mapNotNull { passing(meeting, seed, it, past) } }.orNull()?.takeIf { ways ->
        ways.size == 2 && ((ways[0].points[1] - seed) dot (ways[1].points[1] - seed)) < 0.0 && ways.all { it.points.all(crossing) }
    }
    return walked?.let { (before, after) ->
        val points = before.points.asReversed() + after.points.drop(1)
        val trace = Trace(points, meeting.tangents(points, false), false, before.bends.asReversed() + after.bends)
        IntersectionCurve(a, b, trace).takeIf { curve ->
            ends.toList().all { curve.trace.passes(it, curve.errorBound + tolerance.linear) }
        }
    }?.also { TracingWork.followedThrough++ }
}

/** The walk along [meeting] from [from] the way that heads for [to] until it has passed it, or null where it turns back first. */
private fun passing(meeting: Meeting, from: Vec3, to: Vec3, past: Double): WalkedOut? {
    val chord = to - from
    val tangent = meeting.tangentAt(from, meeting.first.gradient(from) cross meeting.second.gradient(from))
    val heading = if ((tangent dot chord) >= 0.0) tangent else -tangent
    var last = from
    val around = Aabb(from, from).including(to).grown(chord.length)
    val walked = Marcher(meeting, around, past = past).walkOut(from, heading) { at ->
        val back = ((at - last) dot chord) < 0.0
        last = at
        back || ((at - to) dot chord) >= 0.0
    }
    return walked.takeIf { it.points.size > 1 && ((it.points.last() - to) dot chord) >= 0.0 }
}
