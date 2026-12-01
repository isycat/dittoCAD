package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.tried
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3

/**
 * Where [a] and [b] meet within [region], as [intersect] finds it, where the one curve wanted runs through every point
 * of [through], as a blend's cap does through its two ends. Every pair is met as [intersect] meets it, in closed form
 * where it has one; a pair that would be traced is followed from the first point alone, with no search of the region
 * for every branch ([branchThrough]). A branch that cannot be followed, as one lost on the way, is searched for.
 */
internal fun meetingThrough(a: Surface, b: Surface, tolerance: Tolerance, region: Aabb, through: List<Vec3>): SurfaceIntersection {
    val whole = Meet(a, b, tolerance, region, null)
    remembered(whole)?.let { return it }
    val key = Through(through)
    val followed = TracingWork.followedThrough
    return intersect(Meet(a, b, tolerance, region, null, key), Wanted(key, { false }, through = through)) { true }.also {
        // Not followed, it is the whole meeting, as asked of the region alone.
        if (TracingWork.followedThrough == followed) remember(whole, it)
    }
}

/** The points a curve wanted runs through, as a value: a meeting asked through them is not the one asked of its whole region. */
private data class Through(val points: List<Vec3>)

/**
 * The branch where [a] and [b] meet that runs through every point of [through], followed through [region] from the
 * first. Null where the two do not cross at each point and all along the branch, or the branch followed misses a point:
 * the region is then searched.
 */
internal fun branchThrough(a: Surface, b: Surface, tolerance: Tolerance, region: Aabb, through: List<Vec3>): SurfaceIntersection.Curves? {
    val crossing = { p: Vec3 -> (a.gradient(p).normalized() cross b.gradient(p).normalized()).length >= CROSSING }
    val branch = through.firstOrNull()?.takeIf { through.all(crossing) }?.let { tried { branchNear(a, b, it, region) } } ?: return null
    // A branch along which the two come to touch is told apart from the crossing ones only by a search.
    val passes = through.all { branch.trace.passes(it, branch.errorBound + tolerance.linear) } &&
        branch.trace.points.all(crossing)
    if (!passes) return null
    TracingWork.followedThrough++
    return SurfaceIntersection.Curves(listOf(branch))
}
