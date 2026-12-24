package dittocad.kernel.blend

import dittocad.kernel.construct.pairs
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.exact.Predicates
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs

/**
 * Whether a flat face a blend made anew keeps clear of itself: its boundary drawn as chords in its plane, those whose
 * boxes meet asked whether they cross. [noun] is the blend's size, as a refusal names it.
 */
internal class ClearOfItself(private val tolerance: Tolerance, private val noun: String) {
    /** A rebuilt planar face must not cross itself, as a contact line running into another part of a non-convex face would. */
    fun require(face: Face) {
        val plane = face.surface as Plane
        val rings = face.loops.map { loop -> loop.coedges.flatMap { use -> drawn(use, plane) } }
        val segments = rings.flatMapIndexed { ring, points ->
            points.indices.map { index -> Triple(ring, index, points[index] to points[(index + 1) % points.size]) }
        }
        val owners by lazy {
            face.loops.map { loop ->
                loop.coedges.flatMap { use ->
                    val count = steps(use)
                    val edge = use.edge
                    (0 until count).map { step ->
                        val f0 = step.toDouble() / count
                        val f1 = (step + 1).toDouble() / count
                        val span = if (use.forward) {
                            (edge.start + (edge.end - edge.start) * f0) to (edge.start + (edge.end - edge.start) * f1)
                        } else {
                            (edge.end - (edge.end - edge.start) * f0) to (edge.end - (edge.end - edge.start) * f1)
                        }
                        edge to span
                    }
                }
            }
        }
        fun arc(i: Int): RoundChord {
            val (ring, index, line) = segments[i]
            val (edge, span) = owners[ring][index]
            return RoundChord(edge, line, ARC_STEPS, span)
        }

        val crossing = boxesMeeting(segments.map { it.third }).firstOrNull { (i, j) ->
            val a = segments[i].third
            val b = segments[j].third
            when {
                adjacent(segments[i], segments[j], rings) -> false
                crosses(a, b) -> !arcsApart(arc(i), arc(j), plane, tolerance)
                else -> overlaps(a, b) && runsAlong(arc(i).edge, arc(j).edge)
            }
        }
        if (crossing != null) {
            fail(
                FailureKind.INVALID_INPUT,
                "the $noun does not fit on ${face.name}: the blend's edge there runs into another part of the face's boundary",
                crossing.toList().map { arc(it).edge.midpoint },
                listOf(face.name),
                remedy = "use a smaller $noun",
            )
        }
    }

    private fun steps(use: Coedge): Int = if (use.edge.curve is Line) 1 else ARC_STEPS

    private fun drawn(use: Coedge, plane: Plane): List<Vec2> {
        val edge = use.edge
        val steps = steps(use)
        val parameters = (0 until steps).map { step ->
            val fraction = step.toDouble() / steps
            if (use.forward) edge.start + (edge.end - edge.start) * fraction else edge.end - (edge.end - edge.start) * fraction
        }
        return parameters.map { plane.parameters(edge.curve.point(it)) }
    }

    private fun adjacent(a: Triple<Int, Int, Pair<Vec2, Vec2>>, b: Triple<Int, Int, Pair<Vec2, Vec2>>, rings: List<List<Vec2>>): Boolean {
        if (a.first != b.first) return false
        val size = rings[a.first].size
        return (a.second + 1) % size == b.second || (b.second + 1) % size == a.second
    }

    /**
     * The pairs of [segments], by index, whose boxes meet: swept along x in order of their left ends, each against those
     * that start before it ends, so a face's boundary of n segments asks the exact test of the few that lie near each
     * other, not of all n² (report 403). Counted in [BlendWork].
     */
    private fun boxesMeeting(segments: List<Pair<Vec2, Vec2>>): Sequence<Pair<Int, Int>> = sequence {
        val order = segments.indices.sortedBy { minOf(segments[it].first.x, segments[it].second.x) }
        val low = { i: Int -> minOf(segments[i].first.x, segments[i].second.x) }
        val high = { i: Int -> maxOf(segments[i].first.x, segments[i].second.x) }
        val bottom = { i: Int -> minOf(segments[i].first.y, segments[i].second.y) }
        val top = { i: Int -> maxOf(segments[i].first.y, segments[i].second.y) }
        for ((at, i) in order.withIndex()) {
            for (k in at + 1 until order.size) {
                val j = order[k]
                if (low(j) > high(i) + tolerance.linear) break
                if (bottom(j) <= top(i) + tolerance.linear && bottom(i) <= top(j) + tolerance.linear) {
                    BlendWork.count()
                    yield(i to j)
                }
            }
        }
    }

    // An edge used both ways is where two blends met across the face, already made one there ([MetAcross]).
    private fun runsAlong(a: Edge, b: Edge): Boolean = a !== b && a.curve is Line && b.curve is Line

    // A lengthened side can meet another along a span. The section cut then splits the floor at both ends.
    private fun overlaps(a: Pair<Vec2, Vec2>, b: Pair<Vec2, Vec2>): Boolean {
        val along = a.second - a.first
        val other = b.second - b.first
        if (abs(along cross other) > tolerance.angular * along.length * other.length) return false
        val from = b.first - a.first
        val to = b.second - a.first
        val gap = tolerance.linear * along.length
        if (abs(along cross from) > gap || abs(along cross to) > gap) return false
        val first = along dot from
        val last = along dot to
        return minOf(along dot along, maxOf(first, last)) - maxOf(0.0, minOf(first, last)) > gap
    }

    private fun crosses(a: Pair<Vec2, Vec2>, b: Pair<Vec2, Vec2>): Boolean {
        val (p, q) = a
        val (r, s) = b
        return Predicates.orient2d(p, q, r) * Predicates.orient2d(p, q, s) < 0 &&
            Predicates.orient2d(r, s, p) * Predicates.orient2d(r, s, q) < 0
    }

    private companion object {
        const val ARC_STEPS = 24
    }
}
