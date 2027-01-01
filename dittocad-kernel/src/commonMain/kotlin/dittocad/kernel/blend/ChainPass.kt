package dittocad.kernel.blend

import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Meet
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.WorkCounted
import dittocad.kernel.geometry.curvatureBound
import dittocad.kernel.geometry.fitsOffset
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.offset
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sign

internal val seamPasses = WorkCounted()

/**
 * Three fillets of one radius along a run of edges where the faces either side make two smooth chains: a
 * between A1 and B1, the short [b] between A2 and B1, and c between A2 and B2, A1 running on smoothly into A2 across
 * the seam A at [b]'s start and B1 into B2 across the seam B at its end, as a disc's foot round, the round of a wall's
 * foot and an upright round between the wall and the disc meet where the upright stands on the foot round. The ball
 * rolls between the chains and passes from B1 onto B2, then from A1 onto A2, where its centre crosses each seam's normal:
 * passing onto B2 first, it never touches A2 and B1 together, so [b] has no blend of its own. Between the two it rolls on
 * A1 and B2, faces that share no edge, and sweeps a face of its own there; a ends on the ball's arc where it passes
 * onto B2, c where it passes onto A2, the seams end at those passes, and [b] goes under the ball.
 */
internal class ChainPass private constructor(val b: Edge?, val seams: Set<Edge>, val joints: Map<Vertex, Joint>) {
    /**
     * The faces round [b]: the three chosen edges and the two chains, A and B. A larger upright closes [b] up to nothing:
     * [a] and [c] then meet at one corner of the four faces, each chain's [Chain.at] alike.
     */
    private class Run(val a: Edge, val b: Edge?, val c: Edge, val chainA: Chain, val chainB: Chain)

    /** A chain's two faces, [first] beside [Run.a] and [second] beside [Run.c], the [seam] between them and its end at the run. */
    private class Chain(val first: Face, val second: Face, val seam: Edge, val at: Vertex)

    /** A pass from one face of a chain onto the next: where the ball touches the seam, its centre, and its foot on the face across. */
    private class Pass(val onSeam: Vertex, val centre: Vec3, val across: Vertex) {
        fun meets(other: Pass, precision: Double): Boolean = centre.distanceTo(other.centre) <= precision &&
            onSeam.position.distanceTo(other.across.position) <= precision &&
            across.position.distanceTo(other.onSeam.position) <= precision
    }

    companion object {
        /** The passes among [chosen], each blended to [radiusOf] (null for one that is not a round), on [body], read at [fit]. */
        fun among(body: Body, chosen: List<Edge>, radiusOf: (Edge) -> Double?, name: String, fit: Tolerance): List<ChainPass> {
            val runs = chosen.flatMap { b -> listOfNotNull(runAround(body, chosen, b, fit)) } +
                chosen.flatMap { listOf(it.startVertex to it, it.endVertex to it) }.distinctBy { it.first }
                    .flatMap { (corner, edge) -> runsAt(body, chosen, corner, edge, fit) }
            return runs.groupBy { it.a to it.c }.values.mapNotNull { alike ->
                val radius = radiusOf(alike.first().a) ?: return@mapNotNull null
                if (radiusOf(alike.first().c) != radius || alike.first().b?.let(radiusOf).let { it != null && it != radius }) {
                    return@mapNotNull null
                }
                // A pass whose path or faces cannot be made is none: the edges are then blended each along itself, as without it.
                alike.firstNotNullOfOrNull { run ->
                    val convex = body.turnsOut(run.a) == true
                    if (convex && body.turnsOut(run.c) != true) return@firstNotNullOfOrNull null
                    tried { passed(run, radius, convex, name, fit) }
                }
            }
        }

        /**
         * The runs closed up at [corner], a vertex of four faces where two chosen edges meet across two seams, read either way
         * round: which chain the ball passes onto first decides which is A. [edge] is one of the edges there.
         */
        private fun runsAt(body: Body, chosen: List<Edge>, corner: Vertex, edge: Edge, fit: Tolerance): List<Run> {
            val edges = edgesRound(body, corner, edge)
            val (blended, seams) = edges.partition { it in chosen }
            val fits = edges.flatMap(body::facesOn).distinct().size == CORNER_FACES + 1 && edges.size == CORNER_FACES + 1 &&
                blended.size == 2 && seams.all { smoothSeam(body, it, fit) } && blended.all { body.facesOn(it).size == 2 }
            if (!fits) return emptyList()
            val (a, c) = blended
            val (aFaces, cFaces) = listOf(a, c).map(body::facesOn)
            return aFaces.filter { it !in cFaces }.mapNotNull { a1 ->
                val b1 = aFaces.single { it !== a1 }
                val (chainA, chainB) = listOf(a1, b1).map { first ->
                    val seam = seams.singleOrNull { first in body.facesOn(it) } ?: return@mapNotNull null
                    Chain(first, body.facesOn(seam).single { it !== first }, seam, corner)
                }
                Run(a, null, c, chainA, chainB).takeIf { setOf(chainA.second, chainB.second) == cFaces.toSet() }
            }
        }

        /**
         * The edges ending at [corner], found from [edge], one of them, round the faces that meet there: each face's edges
         * there and the faces on those in turn, so that only the corner's own faces are read, never the solid's.
         */
        private fun edgesRound(body: Body, corner: Vertex, edge: Edge): List<Edge> {
            val there = { face: Face -> face.edges.filter { it.startVertex === corner || it.endVertex === corner } }
            return generateSequence(listOf(edge)) { found ->
                found.flatMap(body::facesOn).flatMap(there).distinct().takeIf { it.size > found.size }
            }.last()
        }

        private fun smoothSeam(body: Body, seam: Edge, fit: Tolerance): Boolean =
            body.facesOn(seam).let { it.size == 2 && smoothAlong(seam, it[0], it[1], fit) }

        /** The chosen edge at [end] of [b], a corner of three faces, where the third edge there is a smooth seam; null elsewhere. */
        private fun nextAt(body: Body, chosen: List<Edge>, b: Edge, end: Vertex, fit: Tolerance): Edge? {
            val round = edgesRound(body, end, b)
            val edges = round.filter { it !== b }
            val next = edges.singleOrNull { it in chosen }
            val fits = round.flatMap(body::facesOn).distinct().size == CORNER_FACES && edges.size == 2 && next != null &&
                smoothSeam(body, edges.single { it !== next }, fit)
            return next.takeIf { fits }
        }

        /** The run [b] is the middle of, where its ends are corners of three faces each with one more chosen edge, A and B as above. */
        private fun runAround(body: Body, chosen: List<Edge>, b: Edge, fit: Tolerance): Run? {
            val own = body.facesOn(b).takeIf { it.size == 2 && !b.isClosed }
            val (atA, atB) = b.startVertex to b.endVertex
            val (a, c) = listOf(atA, atB).map { nextAt(body, chosen, b, it, fit) }
            if (own == null || a == null || c == null) return null
            // B1 is the face [b] shares with the run's edge at its A end, A2 the one it shares with the edge at its B end.
            val b1 = body.facesOn(a).singleOrNull { it in own }
            val a2 = body.facesOn(c).singleOrNull { it in own }
            if (b1 == null || a2 == null || b1 === a2) return null
            val a1 = body.facesOn(a).single { it !== b1 }
            val b2 = body.facesOn(c).single { it !== a2 }
            val seamA = edgesRound(body, atA, b).single { it !== b && it !== a }
            val seamB = edgesRound(body, atB, b).single { it !== b && it !== c }
            val run = Run(a, b, c, Chain(a1, a2, seamA, atA), Chain(b1, b2, seamB, atB))
            return run.takeIf { body.facesOn(seamA).toSet() == setOf(a1, a2) && body.facesOn(seamB).toSet() == setOf(b1, b2) }
        }

        /** How far [p] lies out from [face]'s surface, on its outward side. */
        private fun outFrom(face: Face, p: Vec3): Double = face.surface.signedDistance(p) * (if (face.forward) 1.0 else -1.0)

        /**
         * Where the ball of [radius] touching the two faces of [chain] at a point of its seam also touches [across]: its centre
         * at the same signed offset from both sides, the first such point from the run along
         * the seam. Null where no point of the seam has it, or its foot on [across] lies off that face.
         */
        private fun passOver(chain: Chain, across: Face, offset: Double, fit: Tolerance): Pass? {
            val (seam, on) = chain.seam to chain.first
            val centreAt = { t: Double -> seam.curve.point(t).let { p -> p + on.normalAt(p) * offset } }
            val gap = { t: Double -> outFrom(across, centreAt(t)) - offset }
            val (near, far) = if (seam.endVertex === chain.at) seam.end to seam.start else seam.start to seam.end
            // Over a stretch of the seam the centre moves at most 1 + r κ times as far as the seam point does, κ bounding how
            // the face bends within that stretch, and [gap] by no more than the centre: the longest stretch found by halving
            // that so moves the centre no further than [g] never steps over where the gap is nothing. Where the face's bend
            // has no bound at the seam point itself, no stretch is proven.
            val reach = { t: Double, g: Double ->
                val p = seam.curve.point(t)
                val moved = { stretch: Double -> stretch * (1.0 + abs(offset) * on.surface.curvatureBound(p, stretch)) }
                val stretch = if (moved(0.0).isFinite()) generateSequence(abs(g)) { it / 2 }.first { moved(it) <= abs(g) } else 0.0
                stretch / seam.curve.derivative(t).length
            }
            // Found as near as numbers hold, not to the file's fit: the ball's centre there starts its path, which is told
            // from other curves by that fit. A gap within the solid's fit is stepped over by the stretch that fit gives:
            // the solid tells no nearer miss from a touch, so a pass is where the gap changes sign there.
            val t = firstRoot(gap, near to far, reach, fit.linear) ?: return null
            val centre = centreAt(t)
            val foot = across.surface.point(across.surface.parameters(centre))
            if (across.locate(foot, fit) == Containment.OUTSIDE) return null
            return Pass(Vertex(seam.curve.point(t)), centre, Vertex(foot))
        }

        /**
         * The first parameter along [span], from its first towards its second, where [gap] changes sign: stepped by how far
         * [reach] proves a gap as wide as it stands, or as [floor] where it stands within that, keeps its sign, and closed
         * in on where a step changes its sign. Null where it keeps its sign all along, or no step on is proven.
         */
        private fun firstRoot(
            gap: (Double) -> Double,
            span: Pair<Double, Double>,
            reach: (Double, Double) -> Double,
            floor: Double,
        ): Double? {
            val (near, far) = span
            val way = sign(far - near)
            var (t, g) = near to gap(near)
            while (g != 0.0 && (far - t) * way > 0.0) {
                val step = reach(t, maxOf(abs(g), floor))
                val next = (t + way * step).let { if ((far - it) * way < 0.0) far else it }
                if (next == t) return null
                val ahead = gap(next)
                if (ahead * g < 0.0) return bisected(gap, t to g, next)
                t = next
                g = ahead
            }
            return t.takeIf { g == 0.0 }
        }

        /**
         * The root of [gap] between [from], a parameter and its gap, and [to], where it changes sign: halved as far as
         * numbers tell the halves apart, so what is built from it starts as near the root as a number holds.
         */
        private fun bisected(gap: (Double) -> Double, from: Pair<Double, Double>, to: Double): Double {
            var (s, atS) = from
            var u = to
            while (true) {
                val m = ((s + u) / 2).takeIf { it != s && it != u } ?: return s
                val atM = gap(m)
                if (atM == 0.0) return m
                if (atS * atM < 0.0) {
                    u = m
                } else {
                    s = m
                    atS = atM
                }
            }
        }

        private fun passed(run: Run, radius: Double, convex: Boolean, name: String, fit: Tolerance): ChainPass? {
            seamPasses.add()
            val offset = if (convex) -radius else radius
            val fits = listOf(run.chainA.first, run.chainB.second).all { it.surface.fitsOffset(offset * if (it.forward) 1.0 else -1.0) }
            // Onto B2 first: the ball on the seam B1|B2 touches A1, and the one on the seam A1|A2 touches B2.
            val ontoB = if (fits) passOver(run.chainB, run.chainA.first, offset, fit) else null
            val ontoA = ontoB?.let { passOver(run.chainA, run.chainB.second, offset, fit) }
            // The ordinary joint shares one arc when the ball crosses both seams at the same place.
            if (ontoA == null || (run.b == null && ontoA.meets(ontoB, minOf(fit.linear, Tolerance.DEFAULT.linear)))) return null
            val path = middlePath(run, offset, ontoB.centre, ontoA.centre, fit) ?: return null
            val reference = run.chainA.first.surface
            val probe = Pipe(path, radius, reference, -PI)
            val (onA1, onB2) = listOf(run.chainA.first, run.chainB.second).map { footOf(path, it.surface, fit) }
            val middle = (ontoB.centre + ontoA.centre) / 2.0
            val seam = seamAway(probe, onA1.point(onA1.parameter(middle)), onB2.point(onB2.parameter(middle)))
            val surface = probe.copy(seam = seam)
            val arcB = arc(ontoB.centre, radius, ontoB.across, ontoB.onSeam)
            val arcA = arc(ontoA.centre, radius, ontoA.onSeam, ontoA.across)
            val alongA1 = along(onA1, ontoB.across, ontoA.onSeam, middle)
            val alongB2 = along(onB2, ontoB.onSeam, ontoA.across, middle)
            val names = listOf(run.chainA.first, run.chainB.second).map { it.name.value }.sorted()
            val face = Face(
                surface,
                convex,
                listOf(closedLoop(listOf(arcB, alongB2, arcA, alongA1), surface, convex)),
                FaceName(names.joinToString("|", "$name[", "]")),
            )
            val gone = setOfNotNull(run.b)
            val atA = Joint(
                ends = mapOf(run.chainA.seam to ontoA.onSeam),
                contacts = mapOf((run.a to run.chainA.first) to ontoB.across, (run.a to run.chainB.first) to ontoB.onSeam),
                links = mapOf(run.chainA.first to listOf(alongA1)),
                blendEnds = mapOf(run.a to listOf(arcB)),
                corners = listOf(face),
                gone = gone,
            )
            val atB = Joint(
                ends = mapOf(run.chainB.seam to ontoB.onSeam),
                contacts = mapOf((run.c to run.chainA.second) to ontoA.onSeam, (run.c to run.chainB.second) to ontoA.across),
                links = mapOf(run.chainB.second to listOf(alongB2)),
                blendEnds = mapOf(run.c to listOf(arcA)),
                gone = gone,
            )
            val joints = if (run.chainA.at ===
                run.chainB.at
            ) {
                mapOf(run.chainA.at to atA.with(atB))
            } else {
                mapOf(run.chainA.at to atA, run.chainB.at to atB)
            }
            return ChainPass(run.b, setOf(run.chainA.seam, run.chainB.seam), joints)
        }

        /** The two ends of a run closed up to one corner, as one joint there. */
        private fun Joint.with(other: Joint): Joint = Joint(
            ends = ends + other.ends,
            contacts = contacts + other.contacts,
            links = links + other.links,
            blendEnds = blendEnds + other.blendEnds,
            corners = corners + other.corners,
            gone = gone + other.gone,
        )

        /**
         * The ball's centre path from [from] to [to] where it rolls on A1 and B2: their offsets' meeting between the two. Null
         * where the ball does not fit inside one of them, a round of its own size or tighter: it rolls on neither there.
         */
        private fun middlePath(run: Run, offset: Double, from: Vec3, to: Vec3, fit: Tolerance): Curve? {
            val (first, second) = listOf(run.chainA.first, run.chainB.second).map {
                tried { it.surface.offset(offset * (if (it.forward) 1.0 else -1.0)) } ?: return null
            }
            val region = Aabb(from, from).including(to).grown(abs(offset))
            val meeting = intersect(Meet(first, second, fit, region, null, ends = emptyList(), followedPast = 0.0), null) { true }
            val near = { curve: Curve, p: Vec3 -> curve.point(curve.parameter(p)).distanceTo(p) }
            val branch = (meeting as? SurfaceIntersection.Curves)?.curves.orEmpty()
                .filter { near(it, from) <= fit.linear && near(it, to) <= fit.linear }
                .minByOrNull { near(it, from) + near(it, to) } ?: return null
            val (s, t) = listOf(from, to).map(branch::parameter).sorted()
            // A meeting that closes on itself runs between the two both ways round: the ball's is the way its touches
            // midway lie on the two faces.
            val ways = listOfNotNull(s to t, branch.period?.let { t to s + it })
            val rolled = ways.singleOrNull { (a, b) ->
                val midway = branch.point((a + b) / 2)
                run.chainA.first.holds(midway, fit) && run.chainB.second.holds(midway, fit)
            } ?: return null
            return (branch as? IntersectionCurve)?.between(rolled.first, rolled.second) ?: branch
        }

        /** Whether the ball centred at [centre] touches this face's surface at a point of the face. */
        private fun Face.holds(centre: Vec3, fit: Tolerance): Boolean =
            locate(surface.point(surface.parameters(centre)), fit) != Containment.OUTSIDE

        /** The ball's great circle about [centre] from [from] to [to], the short way. */
        private fun arc(centre: Vec3, radius: Double, from: Vertex, to: Vertex): Edge {
            val (u, v) = (from.position - centre) to (to.position - centre)
            val circle = Circle(Frame.fromZ(centre, (u cross v).normalized()), radius)
            return along(circle, from, to, centre + (u + v).normalized() * radius)
        }

        /** A seam half a turn from the middle of the pipe's span between its contacts [one] and [other]. */
        private fun seamAway(pipe: Surface, one: Vec3, other: Vec3): Double {
            val (from, to) = pipe.parameters(one).y to pipe.parameters(other).y
            return from + wrapped(to - from, -PI, TWO_PI) / 2 - PI
        }
    }
}
