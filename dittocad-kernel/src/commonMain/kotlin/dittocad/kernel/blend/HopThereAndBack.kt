package dittocad.kernel.blend

import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops

/**
 * An [edge] of [body] whose ball rolls off a face onto the next and back onto it along that one edge, as the foot of a
 * boss that stands near a rounded edge: its two [hops], each from a crossing on. An edge that closes on itself starts
 * where the ball rolls on the next face.
 */
internal class HopThereAndBack(val body: Body, val edge: Edge, val hops: List<Hop>)

/** The two hops of the ball of [edge] of this body, rolled at [size], as [HopThereAndBack] has them; null where it makes no such two. */
internal fun Body.hopThereAndBack(edge: Edge, size: Double, name: String, tolerance: Tolerance): HopThereAndBack? {
    val users = usesOf[edge]?.takeIf { it.size == 2 && it.count { use -> use.second.forward } == 1 } ?: return null
    val section = Section.Round(size)
    val plain = tried { RollingBall(edge, users, section, name, tolerance) } ?: return null
    return users.firstNotNullOfOrNull { (left, _) ->
        val wall = users.single { it.first !== left }.first
        valleysOf(edge, left, wall, among = null, tolerance).firstNotNullOfOrNull { (valley, onto) ->
            ThereAndBack(Hop(edge, wall, left, onto, valley), plain, tolerance).ofBody(this) { stretch ->
                tried { RollingBall(stretch, users.map { if (it.first === left) onto to it.second else it }, section, name, tolerance) }
            }
        }
    }
}

/** The ball [plain] of [whole]'s edge, looked at for a stretch of the edge along which it rolls on the next face, between two crossings. */
private class ThereAndBack(private val whole: Hop, private val plain: RollingBall, private val tolerance: Tolerance) {
    private val edge = whole.edge
    private val round = edge.end - edge.start

    fun ofBody(body: Body, rolled: (Edge) -> RollingBall?): HopThereAndBack? {
        val (from, to) = stretch() ?: return null
        val ball = rolled(piece(from.from, to.from))
        if (ball == null || !rollsOnto(ball, edge.curve.point(middle(from, to)), whole, plain.size, tolerance)) return null
        if (edge.isClosed) return reseamed(body, from, to)
        return HopThereAndBack(body, edge, listOf(whole.at(from, true), whole.at(to, false)))
    }

    /** The two crossings the ball rolls on the next face between, from the one it rolls off at; null where there are no such two. */
    private fun stretch(): Pair<Crossing, Crossing>? {
        val found = whole.crossings(plain.size, plain.convex).takeIf { it.size == 2 }
            ?.mapNotNull { (foot, centre) -> whole.crossingAt(foot, centre, plain.convex, ahead = true) }
            ?.sortedBy { it.from }?.takeIf { it.size == 2 } ?: return null
        val between = found[0] to found[1]
        val about = (found[1] to found[0].let { it.placedAt(it.from + round) }).takeIf { edge.isClosed }
        return listOfNotNull(between, about).singleOrNull { (from, to) -> passes(middle(from, to)) }
    }

    private fun middle(from: Crossing, to: Crossing): Double = (from.from + to.from) / 2

    /** The hops of the closed edge started where the ball is on the next face, halfway from [from] to [to], on [body] laid so. */
    private fun reseamed(body: Body, from: Crossing, to: Crossing): HopThereAndBack {
        val seam = middle(from, to)
        val start = Vertex(edge.curve.point(seam))
        val turned = Edge(edge.curve, seam, seam + round, start, start)
        val anew = body.with(turned)
        val now = { face: Face -> anew.faces[body.faces.indexOf(face)] }
        val same = Hop(turned, now(whole.wall), now(whole.left), now(whole.onto), whole.valley)
        return HopThereAndBack(anew, turned, listOf(same.at(from, true), same.at(to, false)))
    }

    /** Whether the ball beside [t] of the edge touches the face it rolls off past that face's border. */
    private fun passes(t: Double): Boolean {
        val centre = plain.path.point(plain.path.parameter(edge.curve.point(t)))
        val surface = whole.left.surface
        return whole.left.locate(surface.point(surface.parameters(centre)), tolerance) == Containment.OUTSIDE
    }

    private fun piece(from: Double, to: Double) = Edge(edge.curve, from, to, Vertex(edge.curve.point(from)), Vertex(edge.curve.point(to)))

    /** This hop from [crossing] on, or up to it. */
    private fun Hop.at(crossing: Crossing, ahead: Boolean): Hop {
        val from = if (edge.isClosed) edge.start + wrapped(crossing.from - edge.start, 0.0, round) else crossing.from
        return Hop(edge, wall, left, onto, valley, crossing.placedAt(from, ahead))
    }

    private fun Crossing.placedAt(from: Double, ahead: Boolean = this.ahead) = Crossing(from, ahead, section, foot, centre, convex)

    /** This body with [turned] in the edge's place, which it runs along from another start. */
    private fun Body.with(turned: Edge): Body = Body(
        faces.map { face ->
            if (edge !in face.edges) {
                face
            } else {
                val over = { use: Coedge -> if (use.edge === edge) Coedge(turned, use.forward) else use }
                face.withLoops(face.loops.map { Loop(it.coedges.map(over)) })
            }
        },
        motion,
    )
}
