package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.creasesSince
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.min

/** This chamfer of [picked] of [body], or, refused for one edge alone, that made in the hollow it lies in ([hollowBevelled]). */
internal fun Outcome<Body>.orHollowBevelled(
    body: Body,
    picked: List<Edge>,
    section: Section.Flat,
    name: String,
    asked: Tolerance,
): Outcome<Body> = picked.singleOrNull()?.takeIf { this is Outcome.Failed }
    ?.let { body.hollowBevelled(it, section, name, asked) }?.let { Outcome.Done(it) } ?: this

/**
 * This with the hollow the inside corner [edge] lies in ([hollowAt]) filled under its bevel, carried on past both ends until
 * the faces round the hollow swallow it; null where they do not, or what is made is not sound so. Where the
 * wedge's ends would meet before it went on past the edge's, there is nowhere to carry it on to, and no hollow is closed off.
 */
private fun Body.hollowBevelled(edge: Edge, section: Section.Flat, name: String, asked: Tolerance): Body? {
    val sides = facesOn(edge).takeIf { it.size == 2 && !edge.isClosed } ?: return null
    val fit = asked.over(this)
    val ask = ChamferAsk(this, listOf(edge), emptySet(), section, name, fit)
    val ctx = CarriedChamferContext(ask, edge, sides).takeIf { !it.convex && !it.isPartOfAnEdge }
    val wedges = ctx?.let { ChamferCurveSweep(it).onwardWedges }?.takeIf { it.turnLeft > fit.linear } ?: return null
    return outcomeOf {
        hollowAt(edge, asked, fit)?.let { HollowBevel(ctx, it, wedges).filling() }?.let { Booleans.union(this, it, fit).orFail() }
    }.orNull()?.takeIf {
        it.facesSince(this).none(ask::isWall) && BodyCheck.wholeSince(it, listOf(this), fit) &&
            it.creasesSince(this).size <= creasesSince(it).size
    }
}

/** What the bevel of the edge of [ctx] fills of the [hollow] the edge lies in. */
private class HollowBevel(private val ctx: CarriedChamferContext, private val hollow: Body, private val wedges: OnwardWedges) {
    /** The [part] of the hollow a wedge fills that goes on so far past the edge's ends, [gap] left to go on between them. */
    private inner class Filled(private val past: List<Double>, private val gap: Double, private val part: Body) {
        private val standing = ENDS.map { ctx.keepsEnd(part, it) }
        private var nextStep: Filled? = null
        private var nextComputed = false

        /** The part, where no end of the wedge stands in the hollow. */
        val whole: Body? get() = part.takeIf { true !in standing }

        /** This with the ends that stand in the hollow gone on over half the gap, between them. */
        fun further(): Filled? {
            if (whole != null || gap <= ctx.fit.linear) return null
            if (!nextComputed) {
                nextComputed = true
                nextStep = filled(goneOn(gap / 2), gap / 2)
            }
            return nextStep
        }

        /**
         * Whether the ends that stand in the hollow still do gone on [further] and further, as far as the wedge is a solid: they
         * do at every length up to the longest where they do there, for the one part holds the edge and the wedge as far as them.
         */
        fun standsThroughout(): Boolean {
            if (whole != null) return false
            val gaps = generateSequence(gap) { left -> (left / 2).takeIf { left > ctx.fit.linear } }.drop(1).toList()
            return gaps.isNotEmpty() && longestStanding(gaps)?.standing == standing
        }

        private fun longestStanding(gaps: List<Double>): Filled? {
            val (left, wedge, index) = longestWedge(gaps) ?: return null
            return filledWith(left, wedge) ?: gaps.subList(0, index).asReversed().firstNotNullOfOrNull(::probeAt)
        }

        private fun longestWedge(gaps: List<Double>): Triple<Double, Body, Int>? {
            wedgeAt(gaps.last())?.let { return Triple(gaps.last(), it, gaps.lastIndex) }
            var lo = 0
            var hi = gaps.lastIndex - 1
            var best: Triple<Double, Body, Int>? = null
            while (lo <= hi) {
                val mid = (lo + hi) / 2
                val wedge = wedgeAt(gaps[mid])
                if (wedge != null) {
                    best = Triple(gaps[mid], wedge, mid)
                    lo = mid + 1
                } else {
                    hi = mid - 1
                }
            }
            return best
        }

        private fun wedgeAt(left: Double): Body? {
            HollowWork.probes++
            val at = goneOn(gap - left)
            return outcomeOf { wedges.wedge(at.first(), at.last()) }.orNull()
        }

        private fun filledWith(left: Double, wedge: Body): Filled? {
            val got = outcomeOf { intersected(goneOn(gap - left), left, wedge) }.orNull()
            if (left == gap / 2) {
                nextComputed = true
                nextStep = got
            }
            return got
        }

        private fun probeAt(left: Double): Filled? = wedgeAt(left)?.let { filledWith(left, it) }

        /** How far past the edge's ends the wedge goes with those that stand in the hollow gone on by [over] between them. */
        private fun goneOn(over: Double): List<Double> = past.zip(standing) { at, on -> if (on) at + over / standing.count { it } else at }
    }

    fun filling(): Body? {
        // An arc of up to half a turn is at most half of pi times as long as its chord: each end can leave the hollow.
        val room = min(wedges.turnLeft, hollow.bounds.size.length * PI)
        val first = filled(ENDS.map { room / 2 / ENDS.size }, room / 2)
        return if (first?.standsThroughout() != false) null else generateSequence(first) { it.further() }.last().whole
    }

    private fun filled(past: List<Double>, gap: Double): Filled? =
        wedges.wedge(past.first(), past.last())?.let { intersected(past, gap, it) }

    private fun intersected(past: List<Double>, gap: Double, wedge: Body): Filled? =
        ctx.atEdge(Booleans.intersect(hollow, wedge, ctx.fit).orFail().shells.map { shell -> Body(shell) })
            ?.singleOrNull()?.let { Filled(past, gap, it) }

    private companion object {
        /** The names of a wedge's flat ends. */
        val ENDS = listOf("low", "high")
    }
}
