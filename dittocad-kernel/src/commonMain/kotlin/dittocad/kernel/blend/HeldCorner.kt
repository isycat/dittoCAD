package dittocad.kernel.blend

import dittocad.kernel.construct.Round
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.floor

/**
 * A fillet's ball held in a corner by two rounds of its own radius: at a corner of three faces, [F1, F2 and F3], where
 * F1|F3 and F2|F3 are rounded at the radius already and the fillet runs along F1|F2 and on along the edges those rounds
 * leave by F1 and F2 there. A ball touching a convex round of its own radius from the round's centre side has its centre
 * on the round's spine, so along those edges it cannot roll: it sits where it touches all three faces, as three fillets
 * of one radius meeting at a corner do ([BallCorner]). The fillet along F1|F2 ends on that ball, each round is cut off
 * where the ball touches it, on the ball's great circle there, the edges between the rounds and F1 and F2 near the corner
 * go, and the sphere's patch between the three circles closes the corner.
 */
internal class HeldCorner private constructor(
    /** The fillet's edge between F1 and F2 that ends at the corner. */
    val rim: Edge,
    /** The chosen edges the ball covers, between the rounds and F1, F2 and each other. */
    val held: Set<Edge>,
    /** What happens at each end of [held] but the one on F3: the rim's end, the corner's patch, the rounds' cuts. */
    val joints: Map<Vertex, Joint>,
    /** The edges re-ended where the ball touches F1 and F2. */
    val ended: Set<Edge>,
) {
    /** A chosen edge whose faces include a round of the ball's radius, with the faces that ball touches. */
    private class Holding(val edge: Edge, val rounds: List<Round>, val supports: Set<Face>, val centre: Vec3)

    companion object {
        /**
         * The held corners among [chosen], each edge blended to the size [radiusOf] gives (null for a varying or a flat
         * one), on [body], read at [fit], the precision the body was made to: a file's round is of its radius only as
         * nearly as that.
         */
        fun among(body: Body, chosen: List<Edge>, radiusOf: (Edge) -> Double?, name: String, fit: Tolerance): List<HeldCorner> {
            val holdings = chosen.mapNotNull { edge -> radiusOf(edge)?.let { holding(body, edge, it, fit) } }
            if (holdings.isEmpty()) return emptyList()
            val groups = groupHoldings(holdings, fit.linear)
            val chosenSet = chosen.toSet()
            return groups.mapNotNull { group ->
                corner(body, chosenSet, group, checkNotNull(radiusOf(group.first().edge)), fit)?.held(body, name)
            }
        }

        private fun groupHoldings(holdings: List<Holding>, tol: Double): List<List<Holding>> {
            val groups = ArrayList<ArrayList<Holding>>()
            val cells = LinkedHashMap<Triple<Long, Long, Long>, ArrayList<ArrayList<Holding>>>()
            for (holding in holdings) {
                val existing = nearestGroup(cells, holding.centre, tol)
                if (existing != null) {
                    existing.add(holding)
                } else {
                    val created = ArrayList<Holding>()
                    created.add(holding)
                    groups.add(created)
                    cells.getOrPut(cellOf(holding.centre, tol)) { ArrayList(2) }.add(created)
                }
            }
            return groups
        }

        private fun cellOf(p: Vec3, tol: Double): Triple<Long, Long, Long> =
            Triple(floor(p.x / tol).toLong(), floor(p.y / tol).toLong(), floor(p.z / tol).toLong())

        private fun nearestGroup(
            cells: Map<Triple<Long, Long, Long>, List<ArrayList<Holding>>>,
            centre: Vec3,
            tol: Double,
        ): ArrayList<Holding>? {
            val (x, y, z) = cellOf(centre, tol)
            for (i in -1L..1L) {
                val hit = nearestInSlice(cells, Triple(x + i, y, z), centre, tol)
                if (hit != null) return hit
            }
            return null
        }

        private fun nearestInSlice(
            cells: Map<Triple<Long, Long, Long>, List<ArrayList<Holding>>>,
            base: Triple<Long, Long, Long>,
            centre: Vec3,
            tol: Double,
        ): ArrayList<Holding>? {
            for (j in -1L..1L) {
                for (k in -1L..1L) {
                    val bucket = cells[Triple(base.first, base.second + j, base.third + k)] ?: continue
                    val hit = bucket.firstOrNull { it.first().centre.distanceTo(centre) <= tol }
                    if (hit != null) return hit
                }
            }
            return null
        }

        /** [edge] as one a ball of [radius] is held on: one of its faces a round of that radius, the ball touching three faces. */
        private fun holding(body: Body, edge: Edge, radius: Double, fit: Tolerance): Holding? {
            val faces = body.facesOn(edge).takeIf { it.size == 2 }.orEmpty()
            val rounds = faces.mapNotNull { face -> Rounds.roundOf(body, face.name, fit)?.takeIf { abs(it.radius - radius) <= fit.linear } }
            val convex = rounds.map { it.arc.convex }.distinct().singleOrNull()
            val sides = rounds.flatMap { listOf(it.sides.first, it.sides.second) }.takeIf { all -> all.all { it.size == 1 } }
            val roundFaces = rounds.mapTo(LinkedHashSet()) { it.face }
            val supports = sides?.let { (it.map(Set<FaceName>::single) + faces.map(Face::name).filter { name -> name !in roundFaces }) }
                ?.distinct()?.mapNotNull(body::faceCalled)?.takeIf { it.size == CORNER_FACES }
            if (convex == null || supports == null) return null
            return ballCentre(edge.midpoint, supports, radius, convex, fit)?.let { Holding(edge, rounds, supports.toSet(), it) }
        }

        /** The faces of the corner [group]'s ball is held in: F1, F2 and F3, and the rounds of F1|F3 and F2|F3; null where none. */
        private fun facesOf(body: Body, group: List<Holding>): Faces? {
            val rounds = group.flatMap { it.rounds }.distinctBy { it.face }.takeIf { it.size == 2 } ?: return null
            val (one, other) = rounds.map { round -> setOf(round.sides.first.single(), round.sides.second.single()) }
            val shared = (one intersect other).singleOrNull() ?: return null
            val named = listOf((one - shared).single(), (other - shared).single(), shared, rounds[0].face, rounds[1].face)
            return named.mapNotNull(body::faceCalled).takeIf { it.size == named.size }?.let { found ->
                val (f1, f2, f3) = found.take(CORNER_FACES)
                val (r1, r2) = found.drop(CORNER_FACES)
                Faces(f1, f2, f3, r1, r2, rounds.first().arc.convex)
            }
        }

        /** The corner [group] holds its ball in, where its edges and the rim chosen beside them make one; null otherwise. */
        private fun corner(body: Body, chosen: Set<Edge>, group: List<Holding>, radius: Double, fit: Tolerance): Placed? {
            val faces = facesOf(body, group) ?: return null
            val held = group.mapTo(LinkedHashSet()) { it.edge }
            val vertices = held.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()
            val centre = group.first().centre
            val incident = vertices.flatMap { body.edgesEnding(it) }.distinct()
            // The rounds' ends on F3 meet where the ball touches it: the one end of the held edges on F3.
            val onWall = vertices.singleOrNull { faces.f3 in body.facesAt[it].orEmpty() }
                ?.takeIf { it.position.distanceTo(foot(faces.f3, centre)) <= fit.linear }
            // Rounds that bend the other way than the rim's, as those over an inside upright, hold no ball: it rolls on over them.
            val rim = incident.singleOrNull { edge ->
                edge in chosen && edge !in held && body.facesOn(edge).toSet() == setOf(faces.f1, faces.f2)
            }?.takeIf { convexAlong(it, body.facesOn(it)) == faces.convex }
            // Where the ball touches F1 and F2, on the edges the rounds leave there: a round's tangent edge lies only as
            // nearly as the body's fit, and the vertex must lie on the edge it ends.
            val onEdge = { face: Face, round: Face ->
                incident.singleOrNull { it !in held && body.facesOn(it).toSet() == setOf(face, round) }
                    ?.let { edge -> edge to Vertex(edge.curve.point(edge.curve.parameter(foot(face, centre)))) }
                    ?.takeIf { (_, at) -> at.position.distanceTo(foot(face, centre)) <= fit.linear }
            }
            val along = onEdge(faces.f1, faces.r1)?.let { onF1 -> onEdge(faces.f2, faces.r2)?.let { onF1 to it } }
            if (onWall == null || rim == null || along == null) return null
            return Placed(faces, held, rim, onWall, Ball(centre, radius), along)
        }

        private fun foot(face: Face, centre: Vec3): Vec3 = face.surface.point(face.surface.parameters(centre))
    }

    /** A ball: its centre and radius. */
    private class Ball(val centre: Vec3, val radius: Double)

    /** The five faces round a held corner, the rounds convex or not as the ball sees them. */
    private class Faces(val f1: Face, val f2: Face, val f3: Face, val r1: Face, val r2: Face, val convex: Boolean)

    /**
     * A held corner found: its [faces], the [held] edges, the [rim] reaching them, the vertex [onWall] the rounds'
     * ends on F3 meet at, the [ball], and [along], the edges the rounds leave by F1 and by F2 with where the ball touches
     * each.
     */
    private class Placed(
        val faces: Faces,
        val held: Set<Edge>,
        val rim: Edge,
        val onWall: Vertex,
        val ball: Ball,
        val along: Pair<Pair<Edge, Vertex>, Pair<Edge, Vertex>>,
    ) {
        private val atRim = listOf(rim.startVertex, rim.endVertex).single { end ->
            held.any { end === it.startVertex || end === it.endVertex }
        }
        private val centre = ball.centre
        private val radius = ball.radius
        private val t = along.first.second
        private val b = along.second.second
        private fun foot(face: Face): Vec3 = face.surface.point(face.surface.parameters(centre))

        /**
         * A great circle of the ball, in the plane through its centre and where it touches [from]'s and [to]'s faces, run
         * between their vertices: a round of the radius only as nearly as the body fits leaves those off it by as much.
         */
        private fun arc(from: Pair<Vertex, Face>, to: Pair<Vertex, Face>): Edge {
            val (u, v) = (foot(from.second) - centre) to (foot(to.second) - centre)
            val circle = Circle(Frame.fromZ(centre, (u cross v).normalized()), radius)
            return along(circle, from.first, to.first, centre + (u + v).normalized() * radius)
        }

        private val end = arc(t to faces.f1, b to faces.f2)
        private val cuts = mapOf(faces.r1 to arc(t to faces.f1, onWall to faces.f3), faces.r2 to arc(onWall to faces.f3, b to faces.f2))

        /** The sphere's patch between the three circles, named as a ball corner's is. */
        private fun patch(name: String): Face {
            val middle = (t.position + b.position + onWall.position - centre * CORNER_FACES.toDouble()).normalized()
            val sphere = Sphere(Frame.fromZ(centre, middle.anyPerpendicular(), -middle), radius)
            val names = listOf(faces.f1, faces.f2, faces.f3).map { it.name.value }.sorted()
            return Face(
                sphere,
                faces.convex,
                listOf(closedLoop(listOf(end) + cuts.values, sphere, faces.convex)),
                FaceName(names.joinToString("|", "$name[", "]")),
            )
        }

        /**
         * The joints at the rim's end and at each end of the held edges but the one on F3. Each round gains its cut at the
         * first of those it reaches from the rim: its boundary is walked on from there, whichever way round it runs.
         */
        fun held(body: Body, name: String): HeldCorner {
            val order = ArrayList<Vertex>()
            val passed = LinkedHashSet<Edge>(held.size)
            var current: Vertex? = atRim
            while (current != null) {
                val at = current
                if (at !== onWall) order.add(at)
                val nextEdge = held.firstOrNull { it !in passed && (it.startVertex === at || it.endVertex === at) }
                if (nextEdge != null) {
                    passed.add(nextEdge)
                    current = if (nextEdge.startVertex === at) nextEdge.endVertex else nextEdge.startVertex
                } else {
                    current = null
                }
            }
            val cutAt = cuts.keys.associateWith { round -> order.first { round in body.facesAt[it].orEmpty() } }
            val ends = mapOf(along.first, along.second)
            // A round of the radius only as nearly as the body fits: the ball meets it, F1, F2 and F3 as nearly as that.
            val misses = mapOf(t to foot(faces.f1), b to foot(faces.f2), onWall to foot(faces.f3)).mapValues { (at, on) ->
                maxOf(abs(at.position.distanceTo(centre) - radius), at.position.distanceTo(on))
            }
            val loose = cuts.entries.associate { (round, cut) -> cut to abs(round.surface.signedDistance(cut.midpoint)) }
            val corner = patch(name)
            val joints = order.associateWith { at ->
                val here = body.edgesEnding(at)
                val first = at === atRim
                Joint(
                    ends = ends.filterKeys { it in here },
                    contacts = if (first) mapOf((rim to faces.f1) to t, (rim to faces.f2) to b) else emptyMap(),
                    links = cuts.filterKeys { cutAt[it] === at }.mapValues { listOf(it.value) },
                    blendEnds = if (first) mapOf(rim to listOf(end)) else emptyMap(),
                    corners = if (first) listOf(corner) else emptyList(),
                    gone = held.filterTo(LinkedHashSet()) { it in here },
                    loose = if (first) misses else emptyMap(),
                    looseEdges = if (first) loose else emptyMap(),
                )
            }
            return HeldCorner(rim, held, joints, ends.keys)
        }
    }
}
