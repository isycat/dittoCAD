package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The chamfer of a convex edge no section square to which reaches the asked distances all along, as the rim of a groove
 * tighter than they are: its two faces moved into the body, each by the one distance that puts the bevel's sides where
 * asked at the edge's middle, meet in a spine, and the bevel is ruled between the points of the two faces nearest each
 * point of it, as a rolling ball's fillet is with its arc made flat.
 */
internal class RolledChamfer(private val ctx: CarriedChamferContext, private val sweep: ChamferCurveSweep) {
    private val fit = ctx.fit
    private val from = min(ctx.edge.start, ctx.edge.end)
    private val to = max(ctx.edge.start, ctx.edge.end)
    private val middle = (from + to) / 2
    private val sides = listOf(Side(ctx.first), Side(ctx.second))

    /** How far apart a cubic through points of a curve bending as tightly as the chamfer is wide keeps to it. */
    private val step = ctx.size * sqrt(sqrt(fit.linear / ctx.size))

    fun applyTo(on: Body): Body? {
        if (ctx.first.surface is Plane && ctx.second.surface is Plane) return null
        val open = !ctx.edge.isClosed && ctx.joints.isEmpty()
        val spine = if (open && ctx.convex && !ctx.isPartOfAnEdge) spine() else null
        val (tool, caps) = spine?.let { wedge(it, -reach(it, -1.0, from), reach(it, 1.0, to)) } ?: return null
        if (StandingEnds(ctx).of(on, tool).isNotEmpty()) return null
        val (made, lumps) = ctx.cut(on, tool)
        val runsPast = lumps.any { lump ->
            lump.vertices.any { corner -> caps.any { abs(it(corner.position)) <= ctx.body.fit + fit.linear } }
        }
        return made.takeIf {
            lumps.isNotEmpty() && !runsPast && ctx.leavesNoWall(it) &&
                BodyCheck.wholeSince(it, listOf(on), fit)
        }
    }

    /**
     * How far the wedge follows [spine] one [way]: until the side of the bevel on the face that turns most along the edge
     * has turned as far about it as the edge does by its end, [at], and by the chamfer's size on. What the bevel still
     * cuts there is no longer the edge's, and refused.
     */
    private fun reach(spine: Spine, way: Double, at: Double): Double {
        val (mid, end) = ctx.edge.curve.point(middle) to ctx.edge.curve.point(at)
        val tight = sides.minBy { it.normal(mid) dot it.normal(end) }
        val (facing, turned) = tight.normal(mid).let { it to (it dot tight.normal(end)) }
        val furthest = ctx.body.bounds.size.length
        var s = 0.0
        while (s < furthest && spine.at(way * s)?.let { (tight.normal(it) dot facing) > turned } == true) s += step
        return s + ctx.size
    }

    /** One of the edge's faces, run on past its borders, moved into the body by [depth] as the spine follows it. */
    private inner class Side(face: Face) {
        val surface: Surface = (face.surface as? BSplineSurface)?.runOnPastBorders(ctx.size * 2, fit) ?: face.surface
        val outward = if (face.forward) 1.0 else -1.0
        var depth = 0.0

        fun normal(p: Vec3): Vec3 = surface.normal(surface.parameters(p)) * outward

        fun height(p: Vec3): Double = surface.signedDistance(p) * outward

        /** The side of the bevel on this face where the spine is at [centre]. */
        fun foot(centre: Vec3): Vec3 = centre + normal(centre) * depth

        /** How far [from] goes along [way], no further than the chamfer's size, with the void it leaves the face into still about it. */
        fun clear(from: Vec3, way: Vec3): Double {
            val rate = normal(from) dot way
            var by = ctx.size
            while (by > fit.linear && height(from + way * by) < by * rate / 2) by /= 2
            return by
        }
    }

    /** Where the moved faces meet, from [start] on both ways: through [stations] an even step apart, on the cubic between each two. */
    private inner class Spine(start: Vec3, private val travel: Vec3) {
        private val ahead = arrayListOf(start to along(start, travel))
        private val behind = arrayListOf(start to along(start, travel))

        private fun along(p: Vec3, way: Vec3): Vec3 =
            (sides[0].normal(p) cross sides[1].normal(p)).normalized().let { if ((it dot way) < 0) -it else it }

        /** The spine's point [s] along it from the edge's middle, or null where the moved faces no longer meet. */
        fun at(s: Double): Vec3? {
            val stations = if (s < 0) behind else ahead
            val span = if (s < 0) -step else step
            val before = (s / span).toInt()
            while (stations.size <= before + 1) {
                val (p, way) = stations.last()
                val next = met(p + way * span, way) ?: return null
                stations += next to along(next, way)
            }
            val (p, wayP) = stations[before]
            val (q, wayQ) = stations[before + 1]
            val t = s / span - before
            val rise = t * t * (3 - 2 * t)
            val near = p * (1 - rise) + q * rise + (wayP * (t * (1 - t) * (1 - t)) - wayQ * (t * t * (1 - t))) * span
            return met(near, (wayP * (1 - t) + wayQ * t).normalized())
        }

        /** The point where the moved faces meet in the plane through [near] square to [along]. */
        fun met(near: Vec3, along: Vec3): Vec3? {
            var p = near
            var miss = Double.POSITIVE_INFINITY
            while (true) {
                val (a, b) = sides.map { it.normal(p) }
                val (ha, hb) = sides.map { it.height(p) + it.depth }
                val off = (p - near) dot along
                val now = abs(ha) + abs(hb) + abs(off)
                val turn = a dot (b cross along)
                // Each step all but squares the miss, until rounding is all that is left of it.
                val closing = now < miss / 2 && abs(turn) > fit.angular
                if (!closing) return p.takeIf { now <= fit.linear }
                miss = now
                p -= ((b cross along) * ha + (along cross a) * hb + (a cross b) * off) / turn
            }
        }
    }

    private fun spine(): Spine? {
        val mid = ctx.edge.curve.point(middle)
        val travel = ctx.edge.curve.derivative(middle).normalized()
        val (a, b) = sides.map { it.normal(mid) }
        val intoA = (a cross travel).normalized()
        val intoB = (travel cross b).normalized()
        val across = intoA dot intoB
        sides[0].depth = (ctx.d2 - ctx.d1 * across) / -(a dot intoB)
        sides[1].depth = (ctx.d1 - ctx.d2 * across) / -(b dot intoA)
        if (sides.any { !it.depth.isFinite() || it.depth <= fit.linear }) return null
        return Spine(mid + intoA * ctx.d1 - a * sides[0].depth, travel).takeIf { it.at(0.0) != null }
    }

    /** The bevel's two sides at [s] along [spine], and the edge's point [share] along it. */
    private fun section(spine: Spine, s: Double, share: Double): List<Vec3>? = spine.at(s)?.let { centre ->
        sides.map { it.foot(centre) } + ctx.edge.curve.point(from + (to - from) * share.coerceIn(0.0, 1.0))
    }

    /** The ways out of the body from a [section]: on along the bevel past either side, and off either face at the edge. */
    private fun waysOut(section: List<Vec3>): List<Vec3> {
        val chord = (section[1] - section[0]).normalized()
        return listOf(-chord, chord) + sides.map { it.normal(section[2]) }
    }

    private fun wedge(spine: Spine, low: Double, high: Double): Pair<Body, List<(Vec3) -> Double>>? = outcomeOf {
        val sections = LinkedHashMap<Double, List<Vec3>>()
        val sectionAt = { s: Double ->
            sections.getOrPut(s) { section(spine, s, (s - low) / (high - low)) ?: error("the moved faces part") }
        }
        val sampled = (0..((high - low) / step).toInt()).map { sectionAt(low + step * it) }
        // Off the edge, halfway across the void; along the bevel only by a share small enough that its sides turn no tighter for it.
        val clear = (0..3).map { way ->
            val void = sampled.minOf { sides[way % 2].clear(it[if (way < 2) way else 2], waysOut(it)[way]) }
            if (way < 2) void * step / ctx.size else void / 2
        }
        val at = railSections { s ->
            val section = sectionAt(s)
            val out = waysOut(section)
            listOf(
                section[0] + out[0] * clear[0],
                section[1] + out[1] * clear[1],
                section[2] + out[2] * clear[2] + out[3] * clear[3],
            )
        }
        val h = (high - low) * sqrt(fit.linear)
        val slope = { s: Double, i: Int ->
            val (p, q) = max(low, s - h) to min(high, s + h)
            (at(q)[i] - at(p)[i]) / (q - p)
        }
        val middle = (low + high) / 2
        val flat = at(middle)
        val order = if ((((flat[1] - flat[0]) cross (flat[2] - flat[0])) dot slope(middle, 2)) < 0) listOf(1, 0, 2) else listOf(0, 1, 2)
        val rails = hermitesThrough(order.map { i -> { s: Double -> at(s)[i] } to { s: Double -> slope(s, i) } }, low, high, fit.linear)
        val caps = listOf(low, high).map { s ->
            val (p, q, r) = at(s)
            val square = ((q - p) cross (r - p)).normalized();
            { x: Vec3 -> (x - p) dot square }
        }
        sweep.ruled.between(low, high, rails)?.let { it to caps }
    }.orNull()
}
