package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs

/**
 * Where [a] and [b] meet within [region], as [intersect] finds it, where the one curve wanted runs through every point
 * of [through], as a blend's cap does through its two ends. Every pair is met as [intersect] meets it, in closed form
 * where it has one; a pair that would be traced is followed from the first point alone, with no search of the region
 * for every branch ([branchThrough]). A branch that cannot be followed, as one lost on the way, is searched for, unless
 * [missed], told whether it was lost, gives what to take instead or fails.
 */
internal fun meetingThrough(
    a: Surface,
    b: Surface,
    tolerance: Tolerance,
    region: Aabb,
    through: List<Vec3>,
    missed: ((lost: Boolean) -> SurfaceIntersection.Curves?)? = null,
): SurfaceIntersection {
    val whole = Meet(a, b, tolerance, region, null)
    remembered(whole)?.let { return it }
    val key = Through(through, missed != null)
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
        }, through = through, missed = otherwise),
    ) { true }.also {
        // Not followed, nor anything taken instead, it is the whole meeting, as asked of the region alone.
        if (TracingWork.followedThrough == followed && !instead) remember(whole, it)
    }
}

/**
 * The points a curve wanted runs through, as a value: a meeting asked through them is not the one asked of its whole
 * region, nor one that may take something [instead] of it.
 */
private data class Through(val points: List<Vec3>, val instead: Boolean)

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

/** The sine of the angle the unit normals of the meeting's surfaces make at [p]. */
internal fun Meeting.unitSine(p: Vec3): Double = (first.gradient(p).normalized() cross second.gradient(p).normalized()).length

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
    val on = { p: Vec3 -> listOf(meeting.first, meeting.second).all { abs(it.signedDistance(p)) <= tolerance.linear } }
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
    if (back) return null
    val points = walked.points
    // At a point the walk arrived at the surfaces' normals do not say which way the curve runs: the walk that came to it does.
    val tangents = walked.arrived?.let { meeting.tangents(points, false, upTo = points.lastIndex) + it } ?: meeting.tangents(points, false)
    val curve = IntersectionCurve(meeting.first, meeting.second, Trace(points, tangents, false, walked.bends))
    return curve.takeIf {
        walked.arrived != null || (((points.last() - to) dot chord) >= 0.0 && it.trace.passes(settled, it.errorBound + tolerance.linear))
    }
}
