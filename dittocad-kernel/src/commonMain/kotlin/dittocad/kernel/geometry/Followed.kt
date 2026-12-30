package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.tried
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.sqrt

/**
 * What the curves where two faces' surfaces meet are followed from, instead of searched for over the box the faces
 * share ([followedBranches]): the [stops], the points of both surfaces where either face's boundary meets the other's
 * surface, known before any curve is, and each face's [sides].
 */
internal class Follow(val stops: List<Vec3>, private val sides: List<FaceSide>, val onlyOnRails: Boolean = false) {
    /** The side of the face on [surface], the very surface. */
    fun sideOf(surface: Surface): FaceSide? = sides.firstOrNull { it.surface === surface }
}

/**
 * A face as the meeting of its surface with another sees it: its [surface], the box [low] to [high] of the parameters
 * of all its points, its [extent] in space, and whether it [holds] a point, inside it or on its boundary. Its [seams]
 * are the lines of parameters a loop leaving the box crosses: where the face wraps all round a period of its surface,
 * the box is one whole period, and a loop round the surface crosses the line where its ends meet; where the box is cut
 * at the surface's border, which the face may reach a little past, a loop running past it crosses the line cut along.
 */
internal class FaceSide(
    val surface: Surface,
    val low: Vec2,
    val high: Vec2,
    val extent: Aabb,
    val seams: List<Pair<Vec2, Vec2>>,
    val holds: (Vec3) -> Boolean,
)

/**
 * Where [a] and [b] meet within [region], wanted only on the two faces [follow] gives: every curve piece inside both
 * faces that is not a closed loop starts and ends at a stop, where a face's boundary meets the other surface, so each
 * branch is followed from the stops it passes, and no cell of the region is searched.
 *
 * Where the surfaces cross at a stop, its branch is followed both ways ([Marcher]). Where they touch there, the
 * branches leaving the touching point are ([touchingBranches]); where none leaves it, two tubes touching from outside
 * are shown by their spines to share that point alone ([touchingOnlyAt]). A loop inside both faces passing no stop is
 * ruled out piece by piece over the parameters of one face, the one whose surface's distance is dearer to reach: a closed loop
 * lying in a patch of one surface, the patch in one piece with no hole, has a point where the gradient of the other
 * surface's distance along the patch vanishes, where the other surface's normal is parallel to the patch's. A patch
 * that holds no point of its face, that lies all within a touching point's caps, that keeps too far from the other
 * surface for its bend and the other's to close the gap (second order), or whose normals keep apart from the other
 * surface's over it, holds no such loop. Any other patch is halved across its longer side; a loop in the halved patch
 * but in neither half crosses the line between the halves, where it is found by the other surface's distance along
 * that line and followed from there. The face's seams, round its surface or along a border its box was cut at, are
 * searched first.
 *
 * Null where that does not settle it: a stop off both surfaces' meeting, a touching point it cannot follow, surfaces
 * crossing too shallowly to follow, a point a surface closes to, or patches halved past [MOST_PATCHES]. The region is
 * then searched as before ([tracedBranches]).
 */
internal fun followedBranches(a: Surface, b: Surface, region: Aabb, follow: Follow): SurfaceIntersection.Curves? {
    val (first, second) = (follow.sideOf(a) ?: return null) to (follow.sideOf(b) ?: return null)
    val meeting = Meeting(a, b)
    if (closedOn(meeting, region).isNotEmpty()) return null
    return tried { Following(meeting, region, first, second, follow).curves() }.also {
        if (it == null) TracingWork.unfollowed++ else TracingWork.followedMeetings++
    }
}

private class Following(
    private val meeting: Meeting,
    private val region: Aabb,
    private val first: FaceSide,
    private val second: FaceSide,
    private val follow: Follow,
) {
    private val stops = follow.stops
    private val size = region.size.length
    private val fine = size * FINEST
    private val branches = Branches(meeting, region, emptyList())
    private var touches: List<Touch> = emptyList()
    private var along: List<TouchingBranch> = emptyList()
    private var patches = 0

    /**
     * Where both surfaces are tubes whose spines lie in one plane, a face whose equators every loop of the curve inside
     * both faces crosses, with them ([equatorsWhereLoopsCross]): the cheaper to ask of the two where both have them.
     */
    private val equators: Pair<FaceSide, List<Pair<Vec2, Vec2>>>? by lazy {
        listOf(first to second, second to first).sortedBy { cost(it.first.surface) }
            .firstNotNullOfOrNull { (side, against) -> equatorsWhereLoopsCross(side, against)?.let { side to it } }
    }

    /** The points of each surface asked for at each pair of parameters: a patch's rim is mostly its neighbours'. */
    private val points = LinkedHashMap<Pair<Surface, Vec2>, Vec3>()

    private fun pointOf(surface: Surface, uv: Vec2): Vec3 = points.getOrPut(surface to uv) { surface.point(uv) }

    fun curves(): SurfaceIntersection.Curves? {
        val sines = stops.associateWith(meeting::crossingSine)
        touches = touchesAt(sines)
        // A touching point no curve leaves, where the surfaces only touch, holds no loop round it either: none is ruled out
        // about it by patches. Two tubes touching only there, from outside, are shown to share nothing else by their spines.
        if (touches.any { it.directions.isEmpty() }) {
            val alone = touches.all { it.directions.isEmpty() } && touchingOnlyAt(first, second, touches.map(Touch::point), fine)
            return if (alone) SurfaceIntersection.Curves(emptyList(), touches.map(Touch::point)) else null
        }
        along = if (touches.isEmpty()) emptyList() else touchingBranches(meeting, touches, region)
        // Where loops are found on equators, no patch is halved, however slowly the surfaces part.
        val noPatches = follow.onlyOnRails || equators != null
        val settled = (noPatches || !osculating()) &&
            (noPatches || stops.none { sines.getValue(it) < SHALLOW && !onTouchingBranch(it) }) &&
            stops.all(::followedFrom) && (follow.onlyOnRails || noLoopsLeft())
        return if (settled) SurfaceIntersection.Curves(along + branches.followed, touches.map(Touch::point)) else null
    }

    /**
     * The points where the surfaces touch at a stop, each once, the shallowest stops first: the branches leaving them
     * are found first, and a stop beside one is on one of them. Two stops beside one touching point settle on it alike.
     */
    private fun touchesAt(sines: Map<Vec3, Double>): List<Touch> =
        stops.filter { sines.getValue(it) < CROSSING_SINE }.sortedBy(sines::getValue).fold(emptyList()) { touches, stop ->
            val touch = if (touches.any {
                    it.point.distanceTo(stop) <= fine
                }
            ) {
                null
            } else {
                tried { touchesAmong(meeting, listOf(stop)).singleOrNull() }
            }
            if (touch == null || touches.any { it.point.distanceTo(touch.point) <= fine }) touches else touches + touch
        }

    /**
     * Whether a touching point's caps reach hardly any way, where the surfaces all but osculate: they part as slowly
     * along its branches as where they cross shallowly, and the region is searched as before.
     */
    private fun osculating(): Boolean = along.any { branch ->
        listOfNotNull(branch.start, branch.end).any { it.length < size * STOP_REACH }
    }

    /** Whether [point] lies by a touching point or on a branch leaving one. */
    private fun onTouchingBranch(point: Vec3): Boolean = along.any { it.nearTouch(point) || it.passesWithin(point, size * STOP_REACH) }

    /**
     * Whether the branch through [stop] is known or followed from it. A stop where the surfaces cross shallowly, off
     * any touching point, lies on a curve they all but share: telling that no loop lies beside it asks patches as
     * narrow as the angle, so it is never followed here, unless both are tubes whose spines lie in one plane, whose
     * loops are found where they cross a tube's equators ([equatorsWhereLoopsCross]).
     */
    private fun followedFrom(stop: Vec3): Boolean {
        if (touches.any { it.point.distanceTo(stop) <= fine } || onTouchingBranch(stop) ||
            branches.passes(Found.Seed(stop, fine))
        ) {
            return true
        }
        val seed = meeting.nearest(stop)?.takeIf { it.distanceTo(stop) <= size * STOP_REACH }
        return seed != null && branches.take(Found.Seed(seed, fine))
    }

    /**
     * Whether every loop inside both faces that passes no stop is ruled out, or found and followed: on the equators of
     * one tube where both are tubes whose spines lie in one plane, else over the patches of one face's parameters met
     * with the other's surface ([Patch]). False where that is not settled.
     */
    private fun noLoopsLeft(): Boolean = equators?.let { (side, lines) ->
        val root = Patch(side, if (side === first) second else first, side.low, side.high)
        (side.seams + lines).all { (from, to) -> seededAlong(root, from, to) }
    } ?: noLoopsInPatches()

    // On either side of the equator, torus height is single-valued in the wall angle. A loop crosses the equator or seam.
    private fun wallLoops(side: FaceSide, against: FaceSide): Boolean? {
        val wall = side.surface as? Cylinder ?: return null
        val ring = against.surface as? Torus ?: return null
        if (ring.major <= ring.minor || (wall.frame.z cross ring.frame.z).length != 0.0) return null
        val height = (ring.frame.origin - wall.frame.origin) dot wall.frame.z
        val low = maxOf(side.low.y, height - ring.minor)
        val high = minOf(side.high.y, height + ring.minor)
        if (low >= high) return null
        val root = Patch(side, against, side.low, side.high)
        val reaches = height !in low..high || seededAlong(root, Vec2(side.low.x, height), Vec2(side.high.x, height))
        return reaches && side.seams.all { (a, b) ->
            a.x == b.x && seededAlong(root, Vec2(a.x, low), Vec2(a.x, high))
        }
    }

    /** Whether every loop inside both faces that passes no stop is ruled out, or found and followed, patch by patch. */
    private fun noLoopsInPatches(): Boolean = wallLoops(first, second) ?: wallLoops(second, first) ?: noLoopsHalved()

    private fun noLoopsHalved(): Boolean {
        // The surface whose distance is the cheaper to ask is the one met; the other is halved into patches.
        val (side, against) = if (cost(first.surface) >= cost(second.surface)) first to second else second to first
        val root = Patch(side, against, side.low, side.high)
        val pending = ArrayDeque<Patch>()
        if (side.seams.all { (from, to) -> seededAlong(root, from, to) }) pending += root else return false
        while (pending.isNotEmpty()) {
            val patch = pending.removeLast()
            if (patch.holdsNoLoop()) continue
            val halves = if (patch.radius <= finest(patch) || patches >= MOST_PATCHES) null else halve(patch)
            pending += halves ?: return false
        }
        return true
    }

    /**
     * How small [patch] may be halved to: about a touching point the curve's caps may reach less far than [fine], and
     * patches there are halved on till inside one; beside one, along the branches leaving it, the surfaces cross at an
     * angle that grows with the distance from it.
     */
    private fun finest(patch: Patch): Double {
        if (along.isEmpty()) return fine
        var least = fine
        for (i in along.indices) {
            val branch = along[i]
            branch.start.let { least = minOf(least, (it.touch.point.distanceTo(patch.centre) + it.length) * CAP_SHARE) }
            branch.end?.let { least = minOf(least, (it.touch.point.distanceTo(patch.centre) + it.length) * CAP_SHARE) }
        }
        return least
    }

    /**
     * [patch] in two halves across its longer side, the line between them searched for the other surface: each point
     * of the curve on it inside both faces is followed. Null where a point there cannot be settled on.
     */
    private fun halve(patch: Patch): List<Patch>? {
        val low = patch.low
        val high = patch.high
        val midX = (low.x + high.x) * HALF
        val midY = (low.y + high.y) * HALF
        val surface = patch.surface
        val centre = patch.centre
        val acrossU = pointOf(surface, Vec2(low.x, midY)).distanceTo(centre) + centre.distanceTo(pointOf(surface, Vec2(high.x, midY)))
        val acrossV = pointOf(surface, Vec2(midX, low.y)).distanceTo(centre) + centre.distanceTo(pointOf(surface, Vec2(midX, high.y)))
        val splitU = acrossU >= acrossV
        val lineFrom = if (splitU) Vec2(midX, low.y) else Vec2(low.x, midY)
        val lineTo = if (splitU) Vec2(midX, high.y) else Vec2(high.x, midY)
        if (!seededAlong(patch, lineFrom, lineTo)) return null
        patches += 2
        TracingWork.patches += 2
        return listOf(Patch(patch.side, patch.against, low, lineTo), Patch(patch.side, patch.against, lineFrom, high))
    }

    /**
     * Searches the line of [patch]'s parameters from [from] to [to] for points of the other surface. A piece of it
     * holds none where the other's distance at its middle is more than its slope there and its bend can bring to
     * nothing within the piece ([Meets]); it holds one at most where the slope keeps its sign all along, and then one
     * only where the distance has two signs at its ends; any other piece is halved, down to [fine]. The curve through
     * each point found is followed where it lies inside both faces and no branch followed already passes it. False
     * where a point of the curve is not settled on.
     */
    private fun seededAlong(patch: Patch, from: Vec2, to: Vec2): Boolean {
        val pending = ArrayDeque<LineSegment>()
        pending += LineSegment(from, to, pointOf(patch.surface, from), pointOf(patch.surface, to))
        var last: Vec3? = null
        while (pending.isNotEmpty()) {
            val piece = LinePiece(patch, pending.removeLast())
            TracingWork.linePieces++
            val near = last?.distanceTo(piece.centre)
            val seeded = when (piece.holds) {
                Holds.NONE -> true
                Holds.SPLIT -> {
                    pending += LineSegment(piece.middle, piece.high, piece.centre, piece.end)
                    pending += LineSegment(piece.low, piece.middle, piece.start, piece.centre)
                    true
                }
                Holds.ONE ->
                    (near != null && near <= piece.radius) ||
                        seededFrom(piece.centre, patch, piece.radius).also { last = piece.centre }
                Holds.AT_MOST_FINE -> (near != null && near <= 2 * fine).also { last = piece.centre } ||
                    seededFrom(piece.centre, patch, piece.radius)
            }
            if (!seeded) return false
        }
        return true
    }

    /** What a piece of a line of parameters holds of the other surface. */
    private enum class Holds { NONE, ONE, SPLIT, AT_MOST_FINE }

    /** A parameter segment [low]..[high] with its surface endpoints already evaluated. */
    private class LineSegment(val low: Vec2, val high: Vec2, val start: Vec3, val end: Vec3)

    /** A piece [segment] of a line of [patch]'s parameters, its points, middle and reach. */
    private inner class LinePiece(private val patch: Patch, segment: LineSegment) {
        val low = segment.low
        val high = segment.high
        val start = segment.start
        val end = segment.end
        val middle = (low + high) * HALF
        val centre = pointOf(patch.surface, middle)
        private val halfChord = maxOf(centre.distanceTo(start), centre.distanceTo(end))
        var radius = halfChord * FAR
            private set
        val holds: Holds = holding()

        private fun holding(): Holds {
            val maxRadius = halfChord * FAR
            if (outside(patch.side.extent, centre) > maxRadius || outside(patch.against.extent, centre) > maxRadius) {
                return Holds.NONE
            }
            val dist = patch.against.surface.signedDistance(centre)
            if (abs(dist) > maxRadius) return Holds.NONE
            radius = boundedReach(patch.surface, centre, halfChord)
            val outside = along.any { it.nearTouch(centre, radius) } ||
                outside(patch.side.extent, centre) > radius || outside(patch.against.extent, centre) > radius
            val meets = if (outside) null else Meets(patch.against.surface, centre, radius, dist)
            return when {
                // A piece outside either face's box, or whose middle is further from the other surface than it reaches, holds none.
                meets == null || meets.far -> Holds.NONE
                // Where the other's distance is not smooth about the piece, nothing bounds it: the piece is halved, or is fine.
                !meets.smooth -> if (radius > fine) Holds.SPLIT else Holds.AT_MOST_FINE
                else -> holdingSmooth(meets)
            }
        }

        /** What the piece holds where the other's distance is smooth about it, [meets]: only then is the surface's bend asked. */
        private fun holdingSmooth(meets: Meets): Holds {
            val dx = end.x - start.x
            val dy = end.y - start.y
            val dz = end.z - start.z
            val chordSq = dx * dx + dy * dy + dz * dz
            val chordLen = sqrt(chordSq)
            val mx = (start.x + end.x) * HALF - centre.x
            val my = (start.y + end.y) * HALF - centre.y
            val mz = (start.z + end.z) * HALF - centre.z
            val sagitta = sqrt(mx * mx + my * my + mz * mz)
            val turn = 2 * SAGITTA * sagitta / maxOf(chordSq, Double.MIN_VALUE) + patch.surface.curvatureBound(centre, radius)
            require(chordLen > 0.0) { "a zero vector has no direction" }
            val slope = abs((meets.gradient.x * dx + meets.gradient.y * dy + meets.gradient.z * dz) / chordLen)
            val bend = meets.bend + turn
            return when {
                meets.clearOf(slope, bend) -> Holds.NONE
                // The distance rises one way along all the piece: it crosses nothing where both ends lie on one side.
                slope > bend * radius && end != start ->
                    if (patch.against.surface.signedDistance(start) * patch.against.surface.signedDistance(end) <=
                        0.0
                    ) {
                        Holds.ONE
                    } else {
                        Holds.NONE
                    }
                radius > fine -> Holds.SPLIT
                else -> Holds.AT_MOST_FINE
            }
        }
    }

    /**
     * Follows the curve through the point nearest [near], a point of a line of [patch] within [reach] of a point of the
     * other surface, where it lies inside both faces and no branch followed already passes it: on a branch leaving a
     * touching point that point is the branch's. False where no point near enough is settled on.
     */
    private fun seededFrom(near: Vec3, patch: Patch, reach: Double): Boolean {
        val point = meeting.nearest(near) ?: return false
        val seed = Found.Seed(point, fine)
        val known = branches.passes(seed) || along.any { it.passesWithin(point, fine) || it.nearTouch(point) }
        if (known || !(patch.side.holds(point) && patch.against.holds(point))) return true
        if (point.distanceTo(near) > maxOf(size * STOP_REACH, FAR * reach)) return false
        return branches.take(seed)
    }

    /**
     * The other surface's distance about a point [centre] of a patch or line of [radius]: its value and slope there, and how
     * sharply it may bend within the ball, where the distance is [smooth] there, each ball's point nearest one point of
     * the surface, which bends within reach no more than half as sharply as that far off.
     */
    private class Meets(surface: Surface, val centre: Vec3, val radius: Double, val distance: Double = surface.signedDistance(centre)) {
        val far = abs(distance) > radius
        private val curvature = if (far) 0.0 else surface.curvatureBound(centre, 2 * (abs(distance) + radius))
        val smooth = !far && curvature * (abs(distance) + radius) <= SMOOTH
        val bend = if (smooth) curvature / (1.0 - curvature * (abs(distance) + radius)) else Double.POSITIVE_INFINITY
        val gradient: Vec3 = if (smooth) surface.gradient(centre) else Vec3.ZERO

        /** Whether the distance cannot come to nothing within the ball, rising from its middle by [slope] and bending by [bend] at most. */
        fun clearOf(slope: Double, bend: Double): Boolean =
            far || (smooth && abs(distance) > slope * radius + bend * radius * radius * HALF)
    }

    /**
     * A patch of [side]'s surface over its parameters [low] to [high], met with the surface of [against]: its middle
     * point and unit normal there, and how far from the middle its points reach ([radius]).
     */
    private inner class Patch(val side: FaceSide, val against: FaceSide, val low: Vec2, val high: Vec2) {
        val surface: Surface get() = side.surface
        val centre: Vec3
        val normal: Vec3
        val radius: Double
        private val bend: Double

        init {
            val midX = (low.x + high.x) * HALF
            val midY = (low.y + high.y) * HALF
            val middle = Vec2(midX, midY)
            val s = side.surface
            centre = pointOf(s, middle)
            normal = s.normal(middle)
            val d0 = maxOf(pointOf(s, low).distanceTo(centre), pointOf(s, Vec2(high.x, low.y)).distanceTo(centre))
            val d1 = maxOf(pointOf(s, Vec2(low.x, high.y)).distanceTo(centre), pointOf(s, high).distanceTo(centre))
            val d2 = maxOf(pointOf(s, Vec2(midX, low.y)).distanceTo(centre), pointOf(s, Vec2(midX, high.y)).distanceTo(centre))
            val d3 = maxOf(pointOf(s, Vec2(low.x, midY)).distanceTo(centre), pointOf(s, Vec2(high.x, midY)).distanceTo(centre))
            val reach = maxOf(maxOf(d0, d1), maxOf(d2, d3))
            bend = s.curvatureBound(centre, reach)
            radius = boundedReach(s, centre, reach, bend)
        }

        /**
         * Whether the patch holds no loop of the curve: it holds no point of its face or none of the other's box, it lies
         * all within a touching point's caps, the other's distance comes to nothing nowhere on it, or it has no point
         * where that distance stands still along the surface, the other's slope there square to it, which a loop round a
         * piece of the patch has where the distance is greatest or least within it.
         */
        fun holdsNoLoop(): Boolean = outside(side.extent, centre) > radius || outside(against.extent, centre) > radius ||
            along.any { it.nearTouch(centre, radius) } || Meets(against.surface, centre, radius).let(::clearOf)

        private fun clearOf(meets: Meets): Boolean {
            if (meets.far) return true
            if (!meets.smooth || bend * radius > TRUSTED) return false
            // Along the surface, the other's distance rises from the middle by its slope there, the part of its gradient along the
            // patch, and bends by the two surfaces' bends: the patch's own lifts it off its tangent plane by bend times radius squared.
            val g = meets.gradient
            val gn = g dot normal
            val ax = g.x - normal.x * gn
            val ay = g.y - normal.y * gn
            val az = g.z - normal.z * gn
            val turn = meets.bend + bend * ARC
            if (meets.clearOf(sqrt(ax * ax + ay * ay + az * az), turn)) return true
            // Where the distance stands still the gradient is square to the surface: it turns by the distance's bend,
            // and the normal by the surface's.
            val apart = acos(abs(gn).coerceAtMost(1.0))
            return apart > turn * radius
        }
    }

    /** How much asking a surface's distance costs, roughly: the cheaper of a pair is met, the dearer halved. */
    private fun cost(surface: Surface): Int = when (surface) {
        is Plane -> 0
        is Sphere, is Cylinder, is Cone -> 1
        is Torus -> 2
        is Pipe -> if (surface.spine is IntersectionCurve) DEAREST else DEAR
        is Ruled -> DEAR
        else -> DEAREST
    }

    private companion object {
        /** The share of the region a piece of a patch or a line is finest searched to. */
        const val FINEST = 1e-6

        /** The most patches one meeting is halved into before it is searched as before. */
        const val MOST_PATCHES = 4096

        /** The least sine of the angle the surfaces cross at, at a stop, for its branch to be followed from it alone. */
        const val CROSSING_SINE = 1e-3

        /** The least sine of the angle the surfaces cross at, at a stop, for the curves to be followed. */
        const val SHALLOW = 0.05

        /** How far from a stop, as a share of the region, the curve's point nearest it may lie. */
        const val STOP_REACH = 1e-4
        const val HALF = 0.5

        /** The most a patch may bend over its reach for its reach to be taken from its rim. */
        const val TRUSTED = 0.5

        /** How many times its rim's reach a patch that bends more than [TRUSTED] is taken to reach. */
        const val FAR = 2.0

        /** The most the other's bend times how far its distance is asked may be, for each point to be nearest one of its points. */
        const val SMOOTH = 0.5

        /** How much longer than its chord a path along a patch that bends no more than [TRUSTED] over its reach may be. */
        const val ARC = 1.1

        /** How much asking the distance of a surface searched for, a pipe round a traced curve or a spline, costs. */
        const val DEAREST = 8

        /** How much asking the distance of a pipe round a known curve or a ruled surface costs. */
        const val DEAR = 4

        /** A chord's sagitta s over length l: the arc turns by about 8 s / l squared. */
        const val SAGITTA = 8

        /** How small, as a share of its distance from a touching point and the point's cap, a patch beside it is halved to at least. */
        const val CAP_SHARE = 0.01

        fun boundedReach(surface: Surface, centre: Vec3, reach: Double, bend: Double = surface.curvatureBound(centre, reach)): Double =
            if (bend * reach <= TRUSTED) reach * (1.0 + bend * reach) else reach * FAR

        fun outside(box: Aabb, p: Vec3): Double {
            val x = max(max(box.minX - p.x, 0.0), p.x - box.maxX)
            val y = max(max(box.minY - p.y, 0.0), p.y - box.maxY)
            val z = max(max(box.minZ - p.z, 0.0), p.z - box.maxZ)
            return sqrt(x * x + y * y + z * z)
        }
    }
}
