package dittocad.kernel.construct

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.coincident
import dittocad.kernel.boolean.withSplitEdgesJoined
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Border
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.bending
import dittocad.kernel.geometry.circleThrough
import dittocad.kernel.geometry.partedAlongV
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.geometry.splineBase
import dittocad.kernel.geometry.transposed
import dittocad.kernel.geometry.widened
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.remembered
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FIT_MARGIN
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * A fillet of a body, however it was made, a file's as well as one of ours: the face [face] rounding the edge between
 * its two [sides], running smoothly into each along its rails, its cross-section an arc of [radius]. A side is the faces
 * on one surface it runs into, several where holes cut that surface in pieces. [chain] is every face of the fillet it
 * runs on into, a ball where three meet among them: they come off and go back together.
 */
class Round(
    val face: FaceName,
    val sides: Pair<Set<FaceName>, Set<FaceName>>,
    val arc: Arc,
    val rails: Set<Edge>,
    val chain: Set<FaceName>,
) {
    val radius: Double get() = arc.radius

    /**
     * The radius at which this fillet's middle lies [distance] out along its outward normal from where it lies now: its
     * middle stands a radius times `1 / cos(sweep / 2) - 1` from the sharp edge it rounds, nearer it for a smaller round
     * on an outside edge and further for a smaller one in an inside corner.
     */
    fun radiusMovedBy(distance: Double): Double = radius + (if (arc.convex) -distance else distance) / (1.0 / cos(arc.sweep / 2) - 1.0)

    /**
     * How far this fillet's middle lies from the sharp edge it rounds: moved that far towards it, out from an outside
     * edge or in from an inside corner, it has no radius left. A nearly flat fillet lies very near its edge.
     */
    val closesAt: Double get() = radius * (1.0 / cos(arc.sweep / 2) - 1.0)
}

/** Each face on one side of [this] fillet with each on the other: the edges it rounds lie between such pairs. */
internal fun Round.pairs(): List<Pair<FaceName, FaceName>> = sides.first.flatMap { a -> sides.second.map { b -> a to b } }

/** The work of finding fillets, counted: how many faces were fitted as fillets along curved edges and as balls. */
object RoundWork {
    var sweeps: Long = 0L
        internal set
    var balls: Long = 0L
        internal set
}

/** A fillet's cross-section: an arc of [radius] turning through [sweep] radians, round an outside edge where [convex]. */
data class Arc(val radius: Double, val sweep: Double, val convex: Boolean)

/**
 * Fillets found on any body and edited as fillets: taken off, the faces they rounded meeting again in the sharp edge
 * they rounded, and put back at another radius. A fillet is a cylinder whose rails run along its axis or a torus whose
 * rails run round its axis, each meeting one other face smoothly along each of its two rails; fillets of one radius that
 * run smoothly into each other, and the balls of that radius where they meet, are one chain.
 */
object Rounds {
    /** The most edges a parted corner leaves between two fillets that ran on into each other ([partedBy]). */
    private const val PARTED_EDGES = 3

    /** The fillets of [body]. */
    fun of(body: Body, tolerance: Tolerance = Tolerance.DEFAULT): List<Round> =
        Seen(facesOfEdges(body), tolerance, swept = false).let { seen -> body.faces.mapNotNull { roundOf(seen, it) } }

    /**
     * The fillets of [body], those along curved edges among them: a file's B-spline faces whose ends are arcs of one
     * radius square to them, each running smoothly into a face along either side ([Swept]). They come off as any
     * fillet does.
     */
    fun withSwept(body: Body, tolerance: Tolerance = Tolerance.DEFAULT): List<Round> =
        Seen(facesOfEdges(body), tolerance, swept = true).let { seen -> body.faces.mapNotNull { roundOf(seen, it) } }

    /** [face] of [body] as a fillet, one along a curved edge among them ([withSwept]), or null where it is not one. */
    fun roundOf(body: Body, face: FaceName, tolerance: Tolerance = Tolerance.DEFAULT): Round? =
        body.faces.firstOrNull { it.name == face }?.let { roundOf(Seen(facesOfEdges(body), tolerance, swept = true), it) }

    /**
     * How a body is looked at for its fillets, once for all its faces: the faces either side of each edge, how closely
     * it is made, and whether fillets along curved edges ([swept]) are looked for too. What each face is, a fillet along
     * a curved edge or a ball or neither, is the face's own, worked out once whichever bodies hold it.
     */
    private class Seen(val neighbours: Map<Edge, List<Face>>, val tolerance: Tolerance, val swept: Boolean) {
        private val read = HashMap<Face, Swept?>()

        /**
         * [face] as a fillet along a curved edge, if such are looked for and it is one ([readAmongNeighbours]), asked
         * of each face again and again as chains are followed.
         */
        fun sweptOf(face: Face): Swept? = read.remembered(face) { readAmongNeighbours(face) }

        /**
         * [face] as a fillet along a curved edge, worked out once for the face among the same faces across its edges,
         * at the same tolerance, whichever body holds them: each step of a move looks at the body it moves from anew.
         */
        private fun readAmongNeighbours(face: Face): Swept? =
            face.sweptAmong.of(Triple(face.edges.map { neighbours[it].orEmpty() }, tolerance, swept)) { readOf(face) }

        /**
         * [face] as a fillet along a curved edge: where those are looked for, read by its arcs ([Face.swept]), or, where
         * a file left an edge of it looser than that reads, with its ends read as nearly as the file laid them
         * ([looseness]); and where it has not two rails so, by how it rolls between the faces beside it ([rolledOf]).
         */
        private fun readOf(face: Face): Swept? {
            val read = when {
                !swept -> null
                face.edges.none { looseness(it) > Tolerance.DEFAULT.linear } -> face.swept
                else -> Swept.of(face, ::looseness)
            }
            return read?.takeIf { railsBeside(face, it) == RAILS } ?: rolledOf(face) ?: read
        }

        /** How many edges of [face], [read] so, are no ends and run smoothly into a face beside it, as a fillet's rails do. */
        private fun railsBeside(face: Face, read: Swept): Int = face.edges.count { edge ->
            edge !in read.ends && neighbours[edge].orEmpty().any { it !== face && fitted(face, it, edge) }
        }

        private fun fitted(a: Face, b: Face, edge: Edge): Boolean =
            a.normalAt(edge.midpoint).distanceTo(b.normalAt(edge.midpoint)) <= FITTED

        /**
         * [face] as a round a ball rolled between two faces leaves, where it ends across at a slant and so on no section
         * of the ball, as a file's round between a flared rim and a wall ends where the rounds of the corners meet it (cut
         * bench cup): its two rails run along it, the way it bends least, each smoothly into a face beside it, and every
         * point of it stands off the two by the radius it bends at across its middle as nearly as the file laid it
         * against them. Its other edges are its ends. Null for any other face.
         */
        private fun rolledOf(face: Face): Swept? {
            val surface = face.surface
            val edges = face.loops.singleOrNull()?.takeIf { surface.splineBase != null }?.coedges?.map { it.edge } ?: return null
            val onFace = { p: Vec3 -> surface.point(surface.parameters(p)) }
            val middle = onFace(edges.map { it.midpoint }.reduce(Vec3::plus) / edges.size.toDouble())
            val bend = surface.bending(middle).takeIf { it.runs && it.sharpest != 0.0 }
            // Its rails are looked for only where it bends as a round does.
            val rails = bend?.let { edges }?.mapNotNull { edge ->
                val beside = neighbours[edge].orEmpty().firstOrNull { it !== face } ?: return@mapNotNull null
                val way = edge.curve.derivative((edge.start + edge.end) / 2.0).normalized()
                (edge to beside).takeIf { fitted(face, beside, edge) && abs(way dot surface.bending(onFace(edge.midpoint)).along) >= ALONG }
            }?.takeIf { it.size == RAILS && it[0].second !== it[1].second }
            if (bend == null || rails == null) return null
            val (a, b) = rails.map { it.second.surface }
            val within = maxOf(tolerance.linear, rails.maxOf { looseness(it.first) })
            val points = edges.flatMap { edge ->
                (0..ROLL_SAMPLES).map { onFace(edge.curve.point(edge.start + (edge.end - edge.start) * it / ROLL_SAMPLES)) }
            } + middle
            val radius = 1.0 / abs(bend.sharpest)
            // A round on an outside edge has its middle line inside, against its normal.
            val convex = abs(abs(a.signedDistance(middle - face.normalAt(middle) * radius)) - radius) <
                abs(abs(a.signedDistance(middle + face.normalAt(middle) * radius)) - radius)
            // Each point's normal is found once, whatever radius it is asked to roll at; each radius is asked once.
            val normals = points.map { p -> lazy { face.normalAt(p) } }
            val rolls = RollsAt { r ->
                points.indices.all { i ->
                    val centre = points[i] - normals[i].value * (if (convex) r else -r)
                    abs(abs(a.signedDistance(centre)) - r) <= within && abs(abs(b.signedDistance(centre)) - r) <= within
                }
            }
            val sweep = acos((face.normalAt(rails[0].first.midpoint) dot face.normalAt(rails[1].first.midpoint)).coerceIn(-1.0, 1.0))
            return Swept(radius, (edges - rails.map { it.first }.toSet()).toSet(), sweep, convex, rolls).takeIf { rolls(radius) }
        }

        /**
         * How far off its circle a spline [edge] may lie and still be read as its arc: as far as the file left it off the
         * faces it bounds, a few points of it gauged ([FIT_MARGIN]). An edge further off them than a file is held to
         * ([LOOSEST_FIT]) is not loose but wrong, as [over] holds a solid: it is read as nearly as any other.
         */
        fun looseness(edge: Edge): Double {
            val stray = neighbours[edge].orEmpty().maxOfOrNull { it.strays[edge] ?: 0.0 } ?: 0.0
            return if (stray <= LOOSEST_FIT) stray * FIT_MARGIN else 0.0
        }

        /** [edge]'s circle, a file's spline read as nearly as the file laid it ([looseness]). */
        fun arcOf(edge: Edge): Circle? = Swept.arcOf(edge, looseness(edge))

        /**
         * [face] as the ball where fillets meet: a sphere, or, where fillets along curved edges are looked for, a file's
         * patch fitted to one, worked out once for the face ([Face.ball]).
         */
        fun ballOf(face: Face): Sphere? = face.surface as? Sphere ?: if (swept) face.ball else null

        /**
         * Whether [face] and [other], of [radius] and [otherRadius] as read, are of one radius: as nearly as a file writes
         * an arc, or as nearly as either, a file's round or ball read as loosely as the file laid it, is of the other's: a round read by how it
         * rolls rolls at it, and one read by its arcs, or a ball, has its arcs of about that radius each lying on a circle
         * of it as nearly as the file laid them ([looseness]). A file's fitted arc reads a little off the radius it stands
         * for, the more the more it sags.
         */
        fun alike(face: Face, radius: Double, other: Face, otherRadius: Double): Boolean =
            abs(otherRadius - radius) <= RADII * radius || ofRadius(other, radius) || ofRadius(face, otherRadius)

        /** Whether [face] is of [radius], as [alike] reads it. */
        fun ofRadius(face: Face, radius: Double): Boolean {
            val read = sweptOf(face)
            read?.rolls?.let { return it(radius) }
            val edges = read?.ends ?: face.edges.takeIf { ballOf(face) != null && face.surface !is Sphere }.orEmpty()
            val arcs = edges.mapNotNull { edge -> arcOf(edge)?.takeIf { abs(it.radius - radius) <= radius * GREAT }?.let { edge to it } }
            return arcs.isNotEmpty() && arcs.all { (edge, arc) -> Swept.ofRadius(edge, arc, radius, looseness(edge)) }
        }
    }

    private fun roundOf(seen: Seen, face: Face): Round? {
        val chain = chainOf(seen, face)
        return roundIn(seen, face, chain)?.takeIf { face in chain && !wallBetween(seen, face, it) }?.let { round ->
            // A round read by how it rolls is of the radius of the rounds of its chain read exactly, where it rolls at that.
            val exact = chain.filter { seen.sweptOf(it)?.rolls == null }
                .firstNotNullOfOrNull { member ->
                    (seen.sweptOf(member)?.radius ?: radiusOf(member.surface))?.takeIf { seen.ofRadius(face, it) }
                }
            if (seen.sweptOf(face)?.rolls == null ||
                exact == null
            ) {
                round
            } else {
                Round(round.face, round.sides, round.arc.copy(radius = exact), round.rails, round.chain)
            }
        }
    }

    /**
     * Whether [face], read as [round], is instead the wall between two smaller fillets that round its edges: each of its
     * sides is a fillet of a smaller radius that has [face] for a side of its own. A wall rounded along both its edges
     * runs smoothly into a fillet along each, as a fillet does into its sides, and is told from one by that.
     */
    private fun wallBetween(seen: Seen, face: Face, round: Round): Boolean {
        val beside = face.edges.flatMap { seen.neighbours[it].orEmpty() }.filter { it !== face }.distinct()
        val rounding = { names: Set<FaceName> ->
            beside.filter { it.name in names }.all { side ->
                roundIn(seen, side, setOf(side))?.let {
                    it.radius < round.radius &&
                        (face.name in it.sides.first || face.name in it.sides.second)
                } ==
                    true
            }
        }
        return rounding(round.sides.first) && rounding(round.sides.second)
    }

    /** [face] as a fillet of the faces [chain] it runs on into: rails on the faces outside it alone. */
    private fun roundIn(seen: Seen, face: Face, chain: Set<Face>): Round? =
        seen.sweptOf(face)?.let { sweptIn(seen, face, it, chain) } ?: turnedIn(seen, face, chain)

    /** [face], a cylinder or a torus, as a fillet of the faces [chain] it runs on into. */
    private fun turnedIn(seen: Seen, face: Face, chain: Set<Face>): Round? {
        val (neighbours, tolerance) = seen.neighbours to seen.tolerance
        val radius = radiusOf(face.surface) ?: return null
        val railed = railsOf(seen, face, chain)
        val (near, far) = sidesOf(face, railed) ?: seen.takeIf { it.swept }?.let { outerOf(face, railed) } ?: return null
        val sides = near.map { it.second.name }.toSet() to far.map { it.second.name }.toSet()
        val supports = sides.first + sides.second
        // A face across the edge from both rails' faces is a hole or a pin's own wall between two rounds, not a round.
        val across = face.edges.filter { edge -> neighbours[edge]?.none { it !== face && (it.name in supports || it in chain) } ?: true }
        val sweep = acos((sectionOf(face, near.first().first) dot sectionOf(face, far.first().first)).coerceIn(-1.0, 1.0))
        // An outside edge's round faces away from the axis its arc turns about: its own surface's normal, unturned.
        return Round(face.name, sides, Arc(radius, sweep, face.forward), railed.map { it.first }.toSet(), chain.names()).takeIf {
            sides.first.none { it in sides.second } && across.none { it.curve is Line && radius > it.length(tolerance) }
        }
    }

    /**
     * The rails of the fillet [face] among [chain], each with the face it runs smoothly into: a fillet a file wrote in
     * pieces of one surface, parted along a line of it, has its rails among all of them.
     */
    private fun railsOf(seen: Seen, face: Face, chain: Set<Face>): List<Pair<Edge, Face>> {
        val pieces = chain.filter { it === face || (it.surface == face.surface && it.forward == face.forward) }
        return pieces.flatMap { piece -> piece.edges.map { edge -> piece to edge } }.mapNotNull { (piece, edge) ->
            seen.neighbours[edge]?.firstOrNull { it !== piece && it !in chain }
                ?.takeIf { smooth(piece, it, edge) && runsAlong(seen, face.surface, edge) }
                ?.let { edge to it }
        }
    }

    /**
     * [railed] parted into the fillet's two sides, each where the arc of its section ends on that side, its normal there
     * the same along every rail of it; null where they are not two.
     */
    private fun sidesOf(face: Face, railed: List<Pair<Edge, Face>>): Pair<List<Pair<Edge, Face>>, List<Pair<Edge, Face>>>? {
        val first = railed.firstOrNull()?.let { sectionOf(face, it.first) } ?: return null
        val (near, far) = railed.partition { (edge, _) -> sectionOf(face, edge).distanceTo(first) <= SIDE }
        val other = far.firstOrNull()?.let { sectionOf(face, it.first) }
        return (near to far).takeIf { other != null && far.all { (edge, _) -> sectionOf(face, edge).distanceTo(other) <= SIDE } }
    }

    /**
     * [railed] of a face that is two fillets in one, as a file writes the two round the rims of a wall no thicker than
     * both, its side between them gone: its rails lie at three places of its section, and those at the middle one, on
     * the side's face where the wall is thicker, are apart from the rest; null where they do not lie so. Both fillets
     * come off together, the side there again between them ([Collapse]).
     */
    private fun outerOf(face: Face, railed: List<Pair<Edge, Face>>): Pair<List<Pair<Edge, Face>>, List<Pair<Edge, Face>>>? {
        val places = railed.fold(emptyList<Vec3>()) { found, (edge, _) ->
            sectionOf(face, edge).let { at -> if (found.any { it.distanceTo(at) <= SIDE }) found else found + at }
        }
        if (face.surface !is Cylinder || places.size != DOUBLE) return null
        val middle = places.minBy { place -> places.maxOf { it.distanceTo(place) } }
        val (between, outer) = railed.partition { (edge, _) -> sectionOf(face, edge).distanceTo(middle) <= SIDE }
        return outer to between
    }

    /**
     * Where along its section [face]'s rail [edge] lies: its normal there, in the frame that turns with the section, so
     * that every rail on one side has the same.
     */
    private fun sectionOf(face: Face, edge: Edge): Vec3 {
        val at = edge.midpoint
        val normal = face.normalAt(at)
        return when (val surface = face.surface) {
            // Round a torus's axis: the normal's rise along the axis and its share outward.
            is Torus -> {
                val outward = (at - surface.frame.origin).let { it - surface.frame.z * (it dot surface.frame.z) }.normalized()
                Vec3(normal dot surface.frame.z, normal dot outward, 0.0)
            }
            else -> normal
        }
    }

    /**
     * [face], which [swept] says is rolled along a curved edge, as a fillet of the faces [chain] it runs on into: its
     * two edges that are no ends each run smoothly into a face outside the chain, as nearly as a file fits such a face
     * to the two it rounds. An end a face cuts it off at is no rail, and stops no fillet.
     */
    private fun sweptIn(seen: Seen, face: Face, swept: Swept, chain: Set<Face>): Round? {
        val railed = face.edges.filterNot { it in swept.ends }.mapNotNull { edge ->
            seen.neighbours[edge]?.firstOrNull { it !== face && it !in chain }
                ?.takeIf { face.normalAt(edge.midpoint).distanceTo(it.normalAt(edge.midpoint)) <= FITTED }
                ?.let { edge to it }
        }
        val (near, far) = railed.takeIf { it.size == 2 && it.first().second !== it.last().second }?.let { listOf(it.take(1), it.drop(1)) }
            ?: sidesBetweenEnds(seen, face, swept, chain)
            ?: return null
        // A pipe with no arc turns through the angle between its faces' normals at its rails.
        val sweep = swept.sweep.takeUnless { it.isNaN() }
            ?: acos((face.normalAt(near.first().first.midpoint) dot face.normalAt(far.first().first.midpoint)).coerceIn(-1.0, 1.0))
        val arc = Arc(swept.radius, sweep, swept.convex)
        val sides = near.mapTo(LinkedHashSet()) { it.second.name } to far.mapTo(LinkedHashSet()) { it.second.name }
        return Round(face.name, sides, arc, (near + far).mapTo(LinkedHashSet()) { it.first }, chain.names())
            .takeIf { sides.first.none(sides.second::contains) }
    }

    /**
     * The two sides of [face], read as [swept], each the run of its loop's edges from one of its ends to the other: a
     * side may run along several edges and faces, as where a file parted the face it rounds, each edge running
     * smoothly into a face outside [chain]; or along a piece of the same fillet a file parted lengthwise, its side then
     * that piece's far one. Each side as its rails, each with the face it runs into; null where a side is not so.
     */
    private fun sidesBetweenEnds(seen: Seen, face: Face, swept: Swept, chain: Set<Face>): List<List<Pair<Edge, Face>>>? =
        runsBetween(face, swept.ends)?.map { run ->
            run.flatMap { edge ->
                val across = seen.neighbours[edge]?.singleOrNull { it !== face }?.takeIf { fitted(seen, face, it, edge) } ?: return null
                if (across in chain) farSide(seen, across, edge, swept.radius, chain) ?: return null else listOf(edge to across)
            }
        }

    /**
     * The side of [piece], a piece of a fillet of [radius] a file parted lengthwise along [seam], away from the seam: its
     * rails, each with the face outside [chain] it runs into; null where [piece] is no such piece.
     */
    private fun farSide(seen: Seen, piece: Face, seam: Edge, radius: Double, chain: Set<Face>): List<Pair<Edge, Face>>? {
        val read = seen.sweptOf(piece)?.takeIf { seam !in it.ends && seen.ofRadius(piece, radius) }
        val far = read?.let { runsBetween(piece, it.ends) }?.singleOrNull { seam !in it }
        val rails = far?.map { rail ->
            rail to seen.neighbours[rail]?.singleOrNull { it !== piece && it !in chain }?.takeIf { fitted(seen, piece, it, rail) }
        }
        return rails?.takeIf { pairs -> pairs.all { it.second != null } }?.map { (rail, across) -> rail to checkNotNull(across) }
    }

    private fun Set<Face>.names(): Set<FaceName> = mapTo(LinkedHashSet()) { it.name }

    /**
     * The faces of the fillet [face] runs on into, itself among them: fillets of its radius it meets, smoothly or in a
     * mitre, and the balls of that radius where three meet, each fillet a round of the faces outside them and each ball wholly among them. [face]
     * alone where they are not one fillet.
     */
    private fun chainOf(seen: Seen, face: Face): Set<Face> {
        val neighbours = seen.neighbours
        val radiusOf = { other: Face -> seen.sweptOf(other)?.radius ?: radiusOf(other.surface) }
        val radius = radiusOf(face) ?: return setOf(face)
        val sameRadius = { other: Face ->
            (radiusOf(other) ?: seen.ballOf(other)?.radius)?.let { seen.alike(face, radius, other, it) } ==
                true
        }
        val chain = generateSequence(setOf(face)) { found ->
            found + found.flatMap { member ->
                member.edges.flatMap { edge ->
                    // Fillets meet each other smoothly at a ball, or at a mitre where an edge between them stays sharp:
                    // a hole of their radius crossing one is no fillet, and no part of them.
                    neighbours[edge].orEmpty().filter {
                        it !in found && sameRadius(it) && when {
                            // One along a curved edge runs on across its ends, or in a mitre along an edge that is
                            // no rail of either, as the one over a round meets the next where the faces under them
                            // cross: a fillet it runs out on along its side is one it rounds.
                            seen.sweptOf(member) != null || seen.sweptOf(it) != null -> sweptMeets(seen, member, it, edge, found)
                            // Two pieces of one fillet a file parted along a line of it, each running into one side.
                            piecesOf(seen, member, it, edge) -> true
                            // Two that touch along a rail of either, as an inside round running out on an outside one,
                            // round different edges.
                            listOf(member, it).any { either -> runsAlong(seen, either.surface, edge) } -> false
                            else -> smooth(member, it, edge) || (seen.ballOf(it) == null && roundIn(seen, it, found + it) != null)
                        }
                    }
                }
            }
        }.zipWithNext().first { (before, after) -> before.size == after.size }.first
        val whole = chain.all { member ->
            if (seen.ballOf(member) !=
                null
            ) {
                ballAmong(seen, member, chain)
            } else {
                roundIn(seen, member, chain) != null || cutIn(seen, member, chain)
            }
        }
        return if (whole) chain else setOf(face)
    }

    /**
     * Whether [face], a piece of [chain], is one a later face cut along its side ([CutRuns]): it runs smoothly into one
     * face outside the chain alone, along a rail, its other edges ends on the chain or the cut.
     */
    private fun cutIn(seen: Seen, face: Face, chain: Set<Face>): Boolean {
        val rails = face.edges.flatMap { edge ->
            seen.neighbours[edge].orEmpty().filter { it !== face && it !in chain && fitted(seen, face, it, edge) }
        }
        return rails.isNotEmpty() && rails.distinct().size == 1 && (seen.sweptOf(face)?.radius ?: radiusOf(face.surface)) != null
    }

    /**
     * Whether the ball [ball] lies wholly among the fillets of [chain] it turns, but where the edge a fillet rounds fades
     * out on a crease of two faces the fillet runs on into: its ball runs out on them as a fillet does on its sides.
     */
    private fun ballAmong(seen: Seen, ball: Face, chain: Set<Face>): Boolean = ball.edges.all { edge ->
        val normal = ball.normalAt(edge.midpoint)
        seen.neighbours[edge].orEmpty().all { it === ball || it in chain || normal.distanceTo(it.normalAt(edge.midpoint)) <= FITTED }
    }

    /** Whether one of [a] and [b] is a ball the other, a round, ends on across [edge], the two meeting smoothly there. */
    private fun endsOnBall(seen: Seen, a: Face, b: Face, edge: Edge): Boolean {
        val (balls, others) = listOf(a, b).partition { seen.ballOf(it) != null }
        return balls.isNotEmpty() && others.all { endOf(seen, it, edge) } && fitted(seen, a, b, edge)
    }

    /** Whether [member] of the chain [found] and [other], one of them along a curved edge, run on into each other across [edge]. */
    private fun sweptMeets(seen: Seen, member: Face, other: Face, edge: Edge, found: Set<Face>): Boolean {
        val both = listOf(member, other)
        val mitre = {
            !fitted(seen, member, other, edge) && both.none { railOf(seen, it, edge) } &&
                roundIn(seen, other, found + other) != null
        }
        // A ball a round ends on meets it smoothly across that end.
        return both.all { endOf(seen, it, edge) } || mitre() || endsOnBall(seen, member, other, edge)
    }

    /** Whether [a] and [b] are pieces of one cylinder or torus that meet smoothly across [edge], a line or circle of it along its rails. */
    private fun piecesOf(seen: Seen, a: Face, b: Face, edge: Edge): Boolean =
        a.surface == b.surface && a.forward == b.forward && runsAlong(seen, a.surface, edge) && smooth(a, b, edge)

    /**
     * Whether [edge] runs along [face] as a rail of a fillet does: smoothly into the face across it, as nearly as a file
     * fits a fillet along a curved edge to the faces it rounds ([fitted]).
     */
    private fun railOf(seen: Seen, face: Face, edge: Edge): Boolean =
        seen.neighbours[edge].orEmpty().any { it !== face && fitted(seen, face, it, edge) } ||
            (seen.sweptOf(face) == null && runsAlong(seen, face.surface, edge))

    /** Whether [edge] is an end of the fillet [face], a section across it, and no rail along it. */
    private fun endOf(seen: Seen, face: Face, edge: Edge): Boolean =
        seen.sweptOf(face)?.let { edge in it.ends } ?: (seen.arcOf(edge) != null && !runsAlong(seen, face.surface, edge))

    private fun radiusOf(surface: Surface): Double? = when (surface) {
        is Cylinder -> surface.radius
        is Torus -> surface.minor
        else -> null
    }

    /**
     * Whether [edge] runs the way a fillet's rail does on [surface]: along a cylinder's axis, round a torus's. A file's
     * line along a cylinder may lean off its axis a little, round it, and still lie on it as nearly as the file laid the
     * edge ([Seen.looseness]) all along: it is a rail of it.
     */
    private fun runsAlong(seen: Seen, surface: Surface, edge: Edge): Boolean = when (surface) {
        is Cylinder -> (edge.curve as? Line)?.let { line ->
            val lean = 1.0 - abs(line.direction.normalized() dot surface.frame.z)
            lean <= PARALLEL || (lean <= LEANS && liesOn(surface, edge, maxOf(seen.tolerance.linear, seen.looseness(edge))))
        } == true
        is Torus -> roundAxis(edge.curve, surface.frame)
        else -> false
    }

    /** Whether [curve] is a circle round [axis]: one written so, or where a ball rolling round it touches a face turned about it. */
    private fun roundAxis(curve: Curve, axis: Frame): Boolean = when (curve) {
        is Circle -> coaxial(curve.frame, axis)
        is ContactCurve -> (curve.spine as? Circle)?.let { spine ->
            val places = TURNS.map { curve.point(it) - axis.origin }.map { (it dot axis.z) to (it - axis.z * (it dot axis.z)).length }
            coaxial(spine.frame, axis) &&
                places.all { abs(it.first - places.first().first) + abs(it.second - places.first().second) <= AXIS }
        } == true
        else -> false
    }

    private fun coaxial(circle: Frame, axis: Frame): Boolean =
        abs(abs(circle.z dot axis.z) - 1.0) <= PARALLEL && ((circle.origin - axis.origin) cross axis.z).length <= AXIS

    /**
     * Whether [a] and [b] run smoothly into each other across [edge], as nearly as a file fits a fillet along a curved
     * edge where either is one ([sweptIn]): its B-spline turns from the faces it rounds by up to [FITTED] between the
     * points it was fitted through.
     */
    private fun fitted(seen: Seen, a: Face, b: Face, edge: Edge): Boolean = if (seen.sweptOf(a) != null || seen.sweptOf(b) != null) {
        a.normalAt(edge.midpoint).distanceTo(b.normalAt(edge.midpoint)) <= FITTED
    } else {
        smooth(a, b, edge)
    }

    private fun smooth(a: Face, b: Face, edge: Edge): Boolean = a.normalAt(edge.midpoint).distanceTo(b.normalAt(edge.midpoint)) <= SMOOTH

    private fun Edge.length(tolerance: Tolerance): Double =
        startVertex.position.distanceTo(endVertex.position).takeIf { it > tolerance.linear }
            ?: Double.POSITIVE_INFINITY

    /**
     * [body] with the fillets [faces] taken off, each with the whole chain it runs on into: the faces each rounded meeting
     * again, as sharp as before it was rounded, every other face as it was and keeping its name. A face that is no fillet
     * is refused, saying which.
     */
    fun remove(body: Body, faces: Set<FaceName>, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        removeAmong(body, faces, tolerance) { withSwept(it, tolerance) }

    /** [remove] among the fillets [found] on a body, read anew on what each fillet taken off leaves. */
    private fun removeAmong(body: Body, faces: Set<FaceName>, tolerance: Tolerance, found: (Body) -> List<Round>): Outcome<Body> =
        outcomeOf { takenOff(body, faces, tolerance, found).body }

    /**
     * [body] with the fillets [faces] taken off as [removeAmong] does, and the chains that came off, in the order they go
     * back: each as it was read when it came off, a chain under another read once that one was off, so that it holds
     * the fillets it was one with under it, as the rounds of a bend's rim that meet in mitres once the round laid over
     * their mitres is off (cut bench cup).
     */
    private fun takenOff(body: Body, faces: Set<FaceName>, tolerance: Tolerance, found: (Body) -> List<Round>): Sharp {
        val all = found(body)
        // A chain is listed from each of its fillets in turn: it is one chain however it is listed.
        val chains = chainsOf(all, faces).distinctBy { chain -> chain.mapTo(HashSet()) { it.face } }
        val asked = chains.flatten()
        val named = { rounds: List<Round> -> rounds.mapTo(HashSet()) { it.face } }
        // A fillet laid over another comes off before it, as it was put on after it: the one under it is then whole again.
        val first = laterThan(all, asked).flatMapTo(HashSet()) { it.chain + it.face }
        val over = asked.filter { it.face in first }
        val after = { earlier: Sharp, rest: Set<FaceName> ->
            takenOff(earlier.body, rest, tolerance, found).let { later -> Sharp(later.body, later.chains + earlier.chains) }
        }
        return when {
            over.isNotEmpty() && over.size < asked.size -> after(takenOff(body, named(over), tolerance, found), named(asked) - first)
            // Chains that will not come off at once come off one after another, each read anew on what the last left.
            chains.size > 1 -> outcomeOf { removed(body, asked, tolerance) }.orNull()?.let { Sharp(it, underFirst(chains)) }
                ?: after(takenOff(body, named(chains.first()), tolerance, found), named(chains.drop(1).flatten()))
            else -> Sharp(removed(body, asked, tolerance), chains)
        }
    }

    /**
     * The fillets named [faces], each with its chain, and with them every fillet made after one of them that lies over
     * it, and so on up; empty where none lies over them, or one of [faces] is no fillet. A fillet under another cannot
     * come off alone and leave the later one as it is: that one rounds an edge of it.
     */
    fun withLater(body: Body, faces: Set<FaceName>, tolerance: Tolerance = Tolerance.DEFAULT): Set<FaceName> {
        val all = withSwept(body, tolerance)
        val asked = all.filter { round -> faces.any { it == round.face || it in round.chain } }
        if (faces.any { name -> asked.none { name == it.face || name in it.chain } }) return emptySet()
        val chained = { a: Round, b: Round -> a.face == b.face || a.face in b.chain || b.face in a.chain }
        val whole = { rounds: List<Round> -> all.filter { round -> rounds.any { chained(it, round) } } }
        val grown = generateSequence(whole(asked)) { held -> whole(held + laterThan(all, held)).takeIf { it.size > held.size } }.last()
        return if (grown.size > whole(asked).size) grown.flatMapTo(HashSet()) { it.chain + it.face } else emptySet()
    }

    /**
     * [body] with the fillets [faces] taken off from under the fillets laid over them after: those come off first, and
     * each is laid back where both the faces it rounded are still there to meet. One that rounded an edge of a fillet
     * taken off has gone with it. Null where nothing lies over [faces].
     */
    fun removeFromUnder(body: Body, faces: Set<FaceName>, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body>? {
        val both = withLater(body, faces, tolerance).ifEmpty { return null }
        val all = withSwept(body, tolerance)
        val under = all.filter { round -> faces.any { it == round.face || it in round.chain } }.flatMapTo(HashSet()) { it.chain + it.face }
        return outcomeOf {
            val sharp = remove(body, both, tolerance).orFail()
            val back = all.filter { it.face in both && it.face !in under }.groupBy { it.chain + it.face }.values
            // Each goes back after those it rounds an edge of, as it was put on after them, on the edges whose faces
            // meet once those are back: one that rounded an edge of a fillet taken off has gone with it.
            rounded(sharp, body, underFirst(back.toList()), null, tolerance, meetingOnly = true)
        }
    }

    /**
     * Those of [all] laid over one of [under]: a fillet rounds an edge of one made before it, and so has it for a
     * side, while the earlier one, made when that edge was not there, does not have the later one for a side of its own.
     */
    private fun laterThan(all: List<Round>, under: List<Round>): List<Round> {
        val sidesOf = under.associate { it.face to it.sides.first + it.sides.second }
        return all.filter { round -> (round.sides.first + round.sides.second).any { side -> sidesOf[side]?.contains(round.face) == false } }
    }

    /** Those of [rounds] named [faces], each as the rounds of its whole chain; a face that is no fillet is refused. */
    private fun chainsOf(rounds: List<Round>, faces: Set<FaceName>): List<List<Round>> {
        val notRounds = faces.filter { name -> rounds.none { it.face == name || name in it.chain } }
        if (notRounds.isNotEmpty()) {
            fail(
                FailureKind.INVALID_INPUT,
                "only a fillet comes off this way: ${notRounds.joinToString { it.value }} rounds no edge between two faces",
                faces = notRounds,
            )
        }
        return rounds.filter { it.face in faces || faces.any(it.chain::contains) }.map { it.chain }.distinct()
            .map { chain -> rounds.filter { it.face in chain } }
    }

    private fun removed(body: Body, rounds: List<Round>, tolerance: Tolerance): Body {
        val rails = rounds.flatMap { it.rails }.toSet()
        val closing = rounds.flatMap { it.chain }.toSet()
        // A run of the chain a later face cut along its side comes off first, the face it rounds carried on flat.
        CutRuns.of(body, rounds, closing, tolerance)?.let { cut -> outcomeOf { closedAfter(cut, tolerance) }.orNull()?.let { return it } }
        // A hole or pocket opening in a fillet would close to a point with it: the fillet's wedge is filled instead, the hole cut through it.
        val opened = body.faces.any { face ->
            face.name in closing && BallAnew.sphereOf(face) == null && face.loops.any { loop -> loop.coedges.none { it.edge in rails } }
        }
        if (opened) return Wedges.removed(body, rounds, tolerance)
        val wider = widenedBeside(body, rounds, closing)
        val closed = outcomeOf { Resurfacing(wider, Unrounding(closing, rails), tolerance).result() }
        // A ball a file wrote as a patch, where fillets that come off meet one that stays, is no fillet's to take: a
        // wedge filled beside it would leave it standing, and is not cut to find that out.
        val ended = body.faces.filter { it.name in closing }.flatMap { it.edges }.toSet().let { edges ->
            body.faces.filter { it.name !in closing && it.surface.splineBase != null && it.edges.any(edges::contains) }
                .any { BallAnew.sphereOf(it) != null }
        }
        val wedged = { if (ended) null else outcomeOf { Wedges.removed(body, rounds, tolerance) }.orNull() }
        return closed.orNull() ?: wedged() ?: closed.orFail()
    }

    /** What [cut] leaves of the chain closed as any fillet's faces are, along the rails its fillets have on what the cut left. */
    private fun closedAfter(cut: CutRuns.Cut, tolerance: Tolerance): Body {
        if (cut.closing.isEmpty()) return cut.body
        val rails = withSwept(cut.body, tolerance).filter { it.face in cut.closing }.flatMapTo(HashSet()) { it.rails }
        return Resurfacing(cut.body, Unrounding(cut.closing, rails), tolerance).result()
    }

    /**
     * [body], each fillet a file fitted a B-spline to ([Swept]) that a rail of [rounds] lies along widened past that
     * rail as its ball goes on ([widened]), far enough for the face across the fillet that comes off to meet it again:
     * a fillet laid along where a face cut an earlier one comes off so. The faces are those they were, on more of
     * their surfaces.
     */
    private fun widenedBeside(body: Body, rounds: List<Round>, closing: Set<FaceName>): Body {
        val users = facesOfEdges(body)
        val wider = HashMap<Face, BSplineSurface>()
        rounds.forEach { round ->
            round.rails.forEach { rail ->
                val beside = users[rail].orEmpty().firstOrNull { it.name !in closing } ?: return@forEach
                val swept = Swept.of(beside) ?: return@forEach
                val (surface, border) = railBorder(wider[beside] ?: beside.surface, rail, beside) ?: return@forEach
                val side = (if (swept.convex) -1.0 else 1.0) * (if (beside.forward) 1.0 else -1.0)
                surface.widened(border, swept.radius, side, round.radius * WIDER)?.let { wider[beside] = it }
            }
        }
        if (wider.isEmpty()) return body
        return Body(body.faces.map { face -> wider[face]?.let { Face(it, face.forward, face.loops, face.name, face.origins) } ?: face })
    }

    /**
     * [body] with its fillet [face] at [radius], with the whole chain it runs on into: taken off and put back, the faces
     * it rounds trimmed back to it anew, each face of it keeping its name. Blends laid over it after, as a tray's floor
     * round runs round the round of an inside corner, come off first and go back after it ([resizedUnder]).
     */
    fun resize(body: Body, face: FaceName, radius: Double, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> = outcomeOf {
        resizedUnder(body, face, radius, tolerance) ?: resizedUnderLaid(body, face, radius, tolerance) ?: run {
            val all = withSwept(body, tolerance)
            val chains = piecesOf(body, chainsOf(all, setOf(face)).single(), all, tolerance)
            // An edge the fillets parted where pieces of one of them met is whole again under it, as it was before.
            val bare = removed(body, chains.flatten(), tolerance).withSplitEdgesJoined(tolerance.over(body))
            rounded(bare, body, chains, radius, tolerance)
        }
    }

    /**
     * [resize] of [face] under the fillets a file's solid had laid over it after, as an upright round run on over the
     * round of a bend, its corner rounding the edge where the bend's rounds met: those come off first, each with its
     * whole chain, [face] is read and resized on what is left, its chain whole again there, and they go back at their
     * own radii. Null where none lies over [face].
     */
    private fun resizedUnderLaid(body: Body, face: FaceName, radius: Double, tolerance: Tolerance): Body? {
        val all = withSwept(body, tolerance)
        val asked = all.filter { it.face == face || face in it.chain }.ifEmpty { return null }
        val over = generateSequence(laterThan(all, asked)) { held ->
            (held + laterThan(all, held)).distinct().takeIf { it.size > held.size }
        }
            .last().ifEmpty { return null }
        val taken = takenOff(body, over.mapTo(HashSet()) { it.face }, tolerance) { withSwept(it, tolerance) }
        val resized = resize(taken.body.withSplitEdgesJoined(tolerance.over(body)), face, radius, tolerance).orFail()
        return rounded(resized, body, taken.chains, null, tolerance)
    }

    /**
     * [resize] of [face] under the blends laid over it after: each whole, every face its name says it is of, the balls
     * and canals it turns corners with as well as its fillets, is deleted ([Heals]), [face] resized, and each laid back
     * at its own radius on the edges between the faces its fillets rounded, under its own name, those under first. Null
     * where no blend lies over [face]; refused where one laid over it is no fillet.
     */
    private fun resizedUnder(body: Body, face: FaceName, radius: Double, tolerance: Tolerance): Body? {
        val blends = blendsOver(body, face).ifEmpty { return null }
        val radii = blends.map { (named, faces) ->
            faces.firstNotNullOfOrNull { roundOf(body, it.name, tolerance)?.radius } ?: fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "$named is laid over ${face.value} and is no fillet, so it cannot be laid back over it at another radius",
                faces = faces.map { it.name },
            )
        }
        val names = blends.flatMapTo(HashSet()) { (_, faces) -> faces.map { it.name } }
        // The edges the blends left their faces with, parted where they met each other, are whole again under them.
        val bare = Heals.deleteFaces(body, names, tolerance).orFail().withSplitEdgesJoined(tolerance.over(body))
        return blends.zip(radii).fold(resize(bare, face, radius, tolerance).orFail()) { made, (blend, size) ->
            val (named, faces) = blend
            val edges = faces.map { sidesNamed(it.name.value.removePrefix("$named[")) }.filter { it.size == 2 }.distinct()
                .flatMap { sides -> sides.toList().let { (a, b) -> Blends.edgesBetween(made, FaceName(a), FaceName(b)) } }.distinct()
            Blends.fillet(made, edges, size, named, tolerance).orFail()
        }
    }

    /**
     * The blends laid over [face] after it, each by its name with its faces, and those laid over them, in the order
     * they were laid: a blend's face is named for it with the faces it lies between, `name[side|side]`.
     */
    private fun blendsOver(body: Body, face: FaceName): List<Pair<String, List<Face>>> {
        val blendOf = { of: Face -> of.name.value.substringBefore('[', "").takeIf { named -> named.isNotEmpty() } }
        val byBlend = body.faces.filter { blendOf(it) != null }.groupBy { checkNotNull(blendOf(it)) }
        val over = ArrayList<Pair<String, List<Face>>>()
        val under = HashSet(listOf(face.value))
        while (true) {
            val next = byBlend.entries.firstOrNull { (named, faces) ->
                over.none { it.first == named } && faces.none { it.name.value in under } &&
                    faces.any { sidesNamed(it.name.value.removePrefix("$named[")).any(under::contains) }
            } ?: return over
            over += next.key to next.value
            under += next.value.map { it.name.value }
        }
    }

    /**
     * [chain] and every other chain of [body] that is a piece of the same fillet: one of its faces lies on the surface of
     * one of [chain]'s, between the same two surfaces, as either side of a slot cut through a fillet. They are one fillet
     * and are resized as one, whichever piece is asked for.
     */
    private fun piecesOf(body: Body, chain: List<Round>, all: List<Round>, tolerance: Tolerance): List<List<Round>> {
        val byName = body.faces.associateBy { it.name }
        val worked = tolerance.over(body)
        val same = { a: Round, b: Round -> abs(a.radius - b.radius) <= worked.linear }
        val others = all.filter { it.face !in chain.first().chain }
        val pieces = others.filter { other ->
            chain.any { round -> same(round, other) && coincident(byName.getValue(round.face), byName.getValue(other.face), worked) }
        }.map { it.chain }.distinct().map { names -> others.filter { it.face in names } }
        return listOf(chain) + pieces
    }

    /**
     * [body] with the ball [face], where three of its fillets meet at a corner, moved [distance] along its outward normal
     * at its middle: the whole chain at the radius whose ball lies there ([BallReach]). The ball is a sphere or a file's
     * patch set off from one ([BallAnew.sphereOf]). Null where [face] is no ball of a chain of fillets.
     */
    fun moveBall(body: Body, face: FaceName, distance: Double, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body>? {
        val ball = body.faces.firstOrNull { it.name == face } ?: return null
        val sphere = BallAnew.sphereOf(ball) ?: return null
        val rounds = if (ball.surface is Sphere) of(body, tolerance.over(body)) else withSwept(body, tolerance)
        val chain = rounds.filter { face in it.chain }.takeIf { it.isNotEmpty() } ?: return null
        return outcomeOf {
            val convex = chain.first().arc.convex
            val reach = BallReach.of(ball, sphere, chain, body, tolerance.over(body))
                ?: fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "moving a ball whose fillets do not round three faces meeting at one corner is not built yet",
                    faces = listOf(face),
                )
            val radius = chain.first().radius + (if (convex) -distance else distance) / reach
            resize(body, chain.first().face, radius, tolerance).orFail()
        }
    }

    /**
     * [body] with every fillet beside [faces] taken off, [edit] made to what is left, and the fillets put back as they
     * were on the edges between the faces they rounded, each keeping its name: a hole widened under the fillet round its
     * rim, the fillet rounding the wider rim.
     */
    fun around(
        body: Body,
        faces: Set<FaceName>,
        tolerance: Tolerance = Tolerance.DEFAULT,
        sharp: Outcome<Sharp> = sharpAround(body, faces, tolerance),
        edit: (Body) -> Outcome<Body>,
    ): Outcome<Body> = outcomeOf {
        val bare = sharp.orFail()
        rounded(edit(bare.body).orFail(), body, bare.chains, null, tolerance)
    }

    /** A body with the fillets beside some of its faces taken off, and the [chains] that came off, to go back. */
    class Sharp internal constructor(val body: Body, internal val chains: List<List<Round>>)

    /**
     * [body] with every fillet beside [faces] taken off, as [around] edits it: whatever the edit, so one made ready
     * serves every edit of those faces, as each trial move of a face's range; kept with the body, each step of a drag.
     */
    fun sharpAround(body: Body, faces: Set<FaceName>, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Sharp> =
        body.sharpAmong.of(faces to tolerance) { sharpened(body, faces, tolerance) }

    private fun sharpened(body: Body, faces: Set<FaceName>, tolerance: Tolerance): Outcome<Sharp> = outcomeOf {
        MoveWork.readied++
        val all = withSwept(body, tolerance)
        val beside = all.filter { round -> faces.any { it in round.sides.first || it in round.sides.second } }
        // A fillet laid over one beside the faces rounds an edge of it: it comes off first, and goes back after it.
        val held = generateSequence(beside) { held -> (held + laterThan(all, held)).distinct().takeIf { it.size > held.size } }.last()
        val chains = underFirst(chainsOf(all, held.mapTo(HashSet()) { it.face }))
        val taken = when {
            held.size > beside.size -> takenOff(body, held.mapTo(HashSet()) { it.face }, tolerance) { withSwept(it, tolerance) }
            else -> Sharp(removed(body, chains.flatten(), tolerance), chains)
        }
        // An edge the fillets parted where pieces of one of them met is whole again under it, as it was before.
        Sharp(taken.body.withSplitEdgesJoined(tolerance.over(body)), taken.chains)
    }

    /** [chains] ordered so that each comes after every chain one of its fillets rounds an edge of: as they were put on. */
    private fun underFirst(chains: List<List<Round>>): List<List<Round>> {
        val faces = chains.map { chain -> chain.flatMapTo(HashSet()) { it.chain + it.face } }
        val over = { index: Int, under: Int ->
            index != under && chains[index].any { round -> (round.sides.first + round.sides.second).any { it in faces[under] } }
        }
        val left = chains.indices.toMutableList()
        val ordered = ArrayList<List<Round>>()
        while (left.isNotEmpty()) {
            val next = left.firstOrNull { index -> left.none { over(index, it) } } ?: left.first()
            ordered += chains[next]
            left -= next
        }
        return ordered
    }

    /**
     * [body] with each of [chains] put back on the edges between the faces its fillets round, at [radius] or its own,
     * each face under the name it had in [was]: a fillet's by the faces it rounds, a ball's by those its fillets round.
     */
    private fun rounded(
        body: Body,
        was: Body,
        chains: List<List<Round>>,
        radius: Double?,
        tolerance: Tolerance,
        meetingOnly: Boolean = false,
    ): Body {
        val fillets by lazy { of(was, tolerance.over(was)).flatMap { it.chain }.toSet() }
        return merged(chains).fold(body) { laid, all ->
            val meeting = { round: Round -> round.pairs().any { (a, b) -> Blends.edgesBetween(laid, a, b).isNotEmpty() } }
            val chain = if (meetingOnly) all.filter(meeting).ifEmpty { return@fold laid } else all
            val size = radius ?: chain.first().radius
            // A body read from a file is made as closely as the file says, and what is put back on it is held to no more.
            val worked = tolerance.over(was)
            // An edge parted where nothing else meets it, as by a blend laid back before this one, is whole under it.
            // So is one the chain rounds parted by an edge no longer than the body is made to, as a cut that ran out to
            // nothing leaves: the blend runs on through. Elsewhere such an edge stays, its ends where they are.
            val onChain = rounding(laid, chain)
            val made = laid.withoutPointEdges(maxOf(worked.linear, was.fit)) { !onChain(it) }.withSplitEdgesJoined(worked)
            // A rail joined on across the chain after it was made stays whole: the chain is cut back round it, not blended.
            if (Wedges.joinedOver(was, chain) { fillets }) return@fold Wedges.rounded(made, was, chain, size, worked)
            val blended = outcomeOf { blended(made, was, chain, size, worked, all) }
            blended.orNull() ?: outcomeOf { Wedges.rounded(made, was, chain, size, worked) }.orNull() ?: blended.orFail()
        }
    }

    /**
     * [chains] with those that round edges between the same two faces taken as one: the pieces of a fillet a slot or
     * a hole parts, whose edges are all rounded in the one go.
     */
    private fun merged(chains: List<List<Round>>): List<List<Round>> = chains.fold(emptyList()) { groups, chain ->
        val pairs = chain.flatMap { it.pairs() }.toSet()
        val (same, others) = groups.partition { group -> group.any { round -> round.pairs().any { it in pairs } } }
        others + listOf(same.flatten() + chain)
    }

    /**
     * [body] with [chain] put back by blending the edges between the faces its fillets round, named as in [was]. Pieces
     * of one surface the fillets parted, as a flat face a raised strip's rounded foot runs across, are one face while
     * they are off ([joinedInto]): the edges between that face and the others are rounded, and each piece the fillets
     * part it in again takes the name of the piece that lay nearest it. Each new face is named among the fillets of the
     * [whole] chain, those of it whose faces no longer meet as well as those put back.
     */
    private fun blended(made: Body, was: Body, chain: List<Round>, radius: Double, tolerance: Tolerance, whole: List<Round> = chain): Body {
        val joined = joinedInto(made, was, chain, tolerance)
        val into = { name: FaceName -> joined[name] ?: name }
        val faces = made.faces.associateBy { it.name }
        // A piece of the fillet over a sliver of a face, where the two faces it ran between on either side of it go on
        // into that face, has no edge of its own once the fillet is off: the faces it rounded touch only across the edge
        // where those two meet, from one to the other, and the ball of the fillets either side rolls over its tip there
        // ([dittocad.kernel.blend.RunAcross]).
        val across = { a: FaceName, b: FaceName ->
            val corners = { name: FaceName -> faces[name]?.edges?.flatMap { listOf(it.startVertex, it.endVertex) }.orEmpty().toSet() }
            val (from, to) = corners(into(a)) to corners(into(b))
            made.edges.any { (it.startVertex in from && it.endVertex in to) || (it.startVertex in to && it.endVertex in from) }
        }
        val worked = tolerance.over(was)
        // A face parted while the fillets were off, a piece of it made one with another face on its surface, is
        // looked for in every piece, where the fillet stood.
        val onSurface = { name: FaceName ->
            val piece = was.faces.firstOrNull { it.name == name }
            made.faces.filter { face ->
                piece != null && face.forward == piece.forward &&
                    piece.surface.coincidesWith(face.surface, worked, piece.edges.first().midpoint)
            }.map { it.name } + into(name)
        }
        val picked = chain.associateWith { round ->
            round.pairs().flatMap { (a, b) -> Blends.edgesBetween(made, into(a), into(b)) }.ifEmpty {
                if (chain.size > 1 && round.pairs().any { (a, b) -> across(a, b) }) return@associateWith emptyList()
                val beside = (round.sides.first + round.sides.second).toList()
                fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "the faces ${beside.joinToString { it.value }} no longer meet, so ${round.face.value} has no edge to round",
                    faces = listOf(round.face) + beside,
                )
            }
        }
        val edges = (picked.values.flatten() + partedBy(made, was, chain, into, picked)).distinct()
        val name = chain.first().face.value
        val before = made.faces.mapTo(HashSet()) { it.name }
        val filleted = Blends.fillet(made, edges, radius, name, tolerance).orFail()
        val names = PutBackNames(was, whole, into, { onSurface(it).distinct() }, { it in faces || it in joined }) {
            withSwept(was, tolerance).associate { it.face to (it.sides.first + it.sides.second) }
        }
        // The pieces of each face joined while the fillets were off, each named as the piece of [was] nearest it.
        val pieces = joined.entries.groupBy({ it.value }, { it.key }).mapValues { (kept, others) -> listOf(kept) + others }
        return Body(
            filleted.faces.map { face ->
                val named = when (face.name) {
                    in pieces -> names.nearest(pieces[face.name], face)
                    in before -> face.name
                    // Of the pieces of one fillet, each new face is the one that lay nearest where it lies.
                    else -> names.of(face, sidesNamed(face.name.value.removePrefix("$name[")))
                }
                Face(face.surface, face.forward, face.loops, named ?: face.name)
            },
            filleted.motion,
        )
    }

    /**
     * The edges of [made] that part two fillets of [chain] where they ran on into each other: once a face beside them
     * has moved, a corner where the faces each rounds ran on smoothly into the other's can come apart, and the fillets
     * run on from one to the other along the edges the parted corner leaves between their faces, as they ran on through
     * the corner. Each such run joins an end the [picked] edges of one leave open to an end those of the other leave
     * open, by no more than [PARTED_EDGES] edges, each between two faces the chain's fillets round. The two ran on into
     * each other directly, or through a fillet left with no edge of its own (between two fillets of another chain that
     * now end apart on the parted corner). Where one edge joins two open ends through a face no fillet rounds, the ball
     * rolls across it instead ([dittocad.kernel.blend.RunAcross]).
     */
    private fun partedBy(
        made: Body,
        was: Body,
        chain: List<Round>,
        into: (FaceName) -> FaceName,
        picked: Map<Round, List<Edge>>,
    ): List<Edge> {
        val all = picked.values.flatten().toSet()
        val open = all.flatMap { listOf(it.startVertex, it.endVertex) }.groupingBy { it }.eachCount().filterValues { it == 1 }.keys
        if (open.size < 2) return emptyList()
        val beside = facesOfEdges(made)
        val sides = chain.associateWith { round -> (round.sides.first + round.sides.second).mapTo(HashSet(), into) }
        val rounded = sides.values.flatten().toSet()
        val endsAt = chain.flatMap { round ->
            picked.getValue(round).flatMap { listOf(it.startVertex, it.endVertex) }.filter { it in open }.map { it to round }
        }.groupBy({ it.first }, { it.second })
        val names = { edge: Edge -> beside[edge].orEmpty().map { it.name } }
        val linked = ranOnThrough(was, chain, picked)
        // Fillets that met only through others now left with no edge, the faces under those having gone: a run of
        // edges between faces that did not meet before stands where those were, and is rounded as they were.
        val through = ranOnThrough(was, chain, picked, smoothly = false)
        val fresh = { run: List<Edge> -> run.all { edge -> names(edge).let { (a, b) -> Blends.edgesBetween(was, a, b).isEmpty() } } }
        val walks = EdgeWalks(made) { edge -> edge !in all && names(edge).let { it.size == 2 && it.all { name -> name in rounded } } }
        val joins = { run: List<Edge>, one: Round, other: Round ->
            one !== other && (linked(one, other) || (fresh(run) && through(one, other))) &&
                names(run.first()).any { it in sides.getValue(one) } &&
                names(run.last()).any { it in sides.getValue(other) }
        }
        return open.flatMap { from ->
            walks.runs(from, open, PARTED_EDGES).filter { run ->
                val to = walks.end(from, run)
                (run.size == 1 || !walks.joined(from, to)) &&
                    endsAt[from].orEmpty().any { one -> endsAt[to].orEmpty().any { other -> joins(run, one, other) } }
            }
        }.flatten().distinct()
    }

    /**
     * Whether two of [chain]'s fillets ran on into each other in [was], directly or through those of them, one after
     * another, that have no edge [picked] now. Fillets mitred into each other met at a crease, not running on: they part at the corner as the faces
     * under them do.
     */
    private fun ranOnThrough(
        was: Body,
        chain: List<Round>,
        picked: Map<Round, List<Edge>>,
        smoothly: Boolean = true,
    ): (Round, Round) -> Boolean {
        val wasFaces = was.faces.associateBy { it.name }
        val ranOn = { one: FaceName, other: FaceName ->
            val (a, b) = wasFaces[one] to wasFaces[other]
            a != null && b != null && a.edges.any { edge -> edge in b.edges && (!smoothly || smooth(a, b, edge)) }
        }
        // Those of the whole chain with no edge now, put back or not: the faces they rounded no longer meet.
        val held = chain.filter { picked.getValue(it).isNotEmpty() }.mapTo(HashSet()) { it.face }
        val empty = chain.flatMap { it.chain + it.face }.distinct().filter { it !in held }
        return { one, other ->
            // Out from [one] through those left with no edge, one after another, till [other] is reached.
            val reached = generateSequence(setOf(one.face)) { seen ->
                (seen + empty.filter { mid -> mid !in seen && seen.any { ranOn(it, mid) } }).takeIf { it.size > seen.size }
            }.last()
            (if (smoothly) reached else reached - one.face).any { ranOn(it, other.face) }
        }
    }

    /**
     * The faces [chain]'s fillets round in [was] that are gone from [made], each with the face of [made] it is a piece
     * of: one on its surface, the same way round, that the fillet coming off joined it to.
     */
    private fun joinedInto(made: Body, was: Body, chain: List<Round>, tolerance: Tolerance): Map<FaceName, FaceName> {
        val present = made.faces.mapTo(HashSet()) { it.name }
        val worked = tolerance.over(was)
        return chain.flatMap { it.sides.first + it.sides.second }.distinct().filter { it !in present }.mapNotNull { gone ->
            val piece = was.faces.single { it.name == gone }
            made.faces.firstOrNull {
                it.forward == piece.forward &&
                    piece.surface.coincidesWith(it.surface, worked, piece.edges.first().midpoint)
            }?.let { gone to it.name }
        }.toMap()
    }

    /** The names a blend's name says it lies between, from [after] its opening bracket: parted where no other is open, a side being a blend too. */
    private fun sidesNamed(after: String): Set<String> {
        val depths = after.runningFold(1) { depth, c -> depth + (OPENS[c] ?: 0) }.drop(1)
        val between = after.take(depths.indexOf(0).takeIf { it >= 0 } ?: after.length)
        val parts = between.indices.filter { between[it] == SEPARATOR && depths[it] == 1 }
        return (listOf(-1) + parts).zip(parts + between.length).map { (from, to) -> between.substring(from + 1, to) }.toSet()
    }

    /** How far apart the normals of two rails on one side of a fillet may be, as unit vectors. */
    private const val SIDE = 1e-6

    /** How many of its radii past a rail a fillet that comes off has the fillet beside it widened. */
    private const val WIDER = 3.0

    /** The places of its section a face that is two fillets in one has rails at: either end of it and the middle. */
    private const val DOUBLE = 3

    /** Where round its spine a contact curve is asked for its place, to tell a circle round the axis from any other. */
    private val TURNS = listOf(0.0, 1.0, 2.0, 4.0)

    /** What separates the faces a blend's own name says it lies between. */
    private const val SEPARATOR = '|'

    /** How many more brackets are open after a character of a blend's name. */
    private val OPENS = mapOf('[' to 1, ']' to -1)

    /** How far apart two unit normals may be along the rail of a fillet a file fitted a B-spline to. */
    private const val FITTED = 1e-2

    /** How far apart two radii may be, as a share of either, for their fillets to be one: as nearly as a file writes an arc as a spline. */
    private const val RADII = 1e-5

    /** How far off a radius, as a share of it, an arc of a file's round or ball may read and still be gauged as one of that radius. */
    private const val GREAT = 1e-2

    /** How many rails a fillet runs along. */
    private const val RAILS = 2

    /** How nearly, as a cosine, a rail of a round read by how it rolls runs the way the round bends least. */
    private const val ALONG = 0.9

    /** At how many places along each edge a round read by how it rolls is gauged. */
    private const val ROLL_SAMPLES = 8

    /** How far apart two unit normals may be along an edge for its faces to run smoothly into each other. */
    private const val SMOOTH = 1e-4

    /** How far from parallel a rail may lie, as the cosine's shortfall. */
    private const val PARALLEL = 1e-9

    /** How far, as one less the cosine, a file's line along a cylinder may lean off its axis and still be read as a rail where it lies on it. */
    private const val LEANS = 1e-4

    /** How far off a torus's axis a rail's centre may lie, in millimetres. */
    private const val AXIS = 1e-6
}

/**
 * Whether a round rolls at each radius asked ([at]), each worked out once: a chain asks each of its members at the
 * radii of the others again and again. Read by any thread: two asking at once may both work one out.
 */
private class RollsAt(private val at: (Double) -> Boolean) : (Double) -> Boolean {
    @Volatile
    private var known: Map<Double, Boolean> = emptyMap()

    override fun invoke(radius: Double): Boolean = known[radius] ?: at(radius).also { known = known + (radius to it) }
}

/**
 * A face rolled along a curved edge, as a file holds a fillet there: no cylinder or torus, each of its [ends] an arc of
 * the ball's [radius] square to it, turning through [sweep] radians, round an outside edge where [convex].
 */
internal class Swept(
    val radius: Double,
    val ends: Set<Edge>,
    val sweep: Double,
    val convex: Boolean,
    /** Whether a round read by how it rolls between its faces ([Rounds]) rolls at a radius as nearly as the file laid it: null for one read by its arcs. */
    val rolls: ((Double) -> Boolean)? = null,
) {
    companion object {
        /**
         * [face] as one: a single loop on a surface of no closed form, its arcs all of one radius, each a section of the
         * ball rolled, the face's normal along it pointing to or from its centre; or a pipe of one radius, as our own
         * fillets make along a curved edge, whose ball is its own, though it end in mitres with no arc. Null for any other
         * face. A pipe with no arc has no [sweep] of its own here: it is read from its rails ([NO_SWEEP]). A spline edge is
         * read as an arc as nearly as [within] says the file laid it.
         */
        fun of(face: Face, within: (Edge) -> Double = { 0.0 }): Swept? {
            val pipe = (face.surface as? Pipe)?.takeUnless { it.varies }
            val loop = face.loops.singleOrNull()?.takeIf { face.surface.splineBase != null || pipe != null } ?: return null
            val arcs = loop.coedges.map { it.edge }.mapNotNull { edge ->
                val circle = arcOf(edge, within(edge)) ?: return@mapNotNull null
                val out = (edge.midpoint - circle.frame.origin).normalized()
                (edge to circle).takeIf { (face.normalAt(edge.midpoint) cross out).length <= SQUARE }
            }
            // A circle's own radius is the one the file meant; a spline's is as near it as the file wrote its points.
            val (first, circle) = arcs.sortedBy { it.first.curve !is Circle }.firstOrNull()
                ?: return pipe?.let { piped(face, it, loop.coedges.first().edge.midpoint) }
            val convex = ((first.midpoint - circle.frame.origin) dot face.normalAt(first.midpoint)) > 0.0
            return Swept(circle.radius, arcs.map { it.first }.toSet(), sweepOf(first, circle), convex)
                .takeIf { arcs.all { (edge, arc) -> ofRadius(edge, arc, circle.radius, within(edge)) } }
        }

        /**
         * Whether [edge], lying on [arc], is an arc of [radius]: its own radius that one, or, for a spline a file laid
         * no nearer than [within], its points within that of the circle of [radius] through its ends in its plane.
         */
        fun ofRadius(edge: Edge, arc: Circle, radius: Double, within: Double): Boolean {
            if (abs(arc.radius - radius) <= RADII * radius) return true
            if (edge.curve is Circle || within <= 0.0) return false
            val points = pointsOf(edge)
            val (from, to) = points.first() to points.last()
            val middle = (from + to) / 2.0
            val half = from.distanceTo(to) / 2.0
            if (half >= radius) return false
            // The centre stands off the chord's middle, in the arc's plane, on the side away from the arc's own middle.
            val across = (arc.frame.z cross (to - from)).normalized()
            val side = if (((points[ARC_SAMPLES / 2] - middle) dot across) > 0.0) -1.0 else 1.0
            val centre = middle + across * (side * sqrt(radius * radius - half * half))
            return points.all { abs(it.distanceTo(centre) - radius) <= within }
        }

        /** The points a spline [edge] is looked at in. */
        private fun pointsOf(edge: Edge): List<Vec3> =
            (0..ARC_SAMPLES).map { edge.curve.point(edge.start + (edge.end - edge.start) * it / ARC_SAMPLES) }

        /**
         * [edge]'s circle: its own, or the one a file's spline lies on, as nearly as the file wrote the circle's points;
         * null where it lies on none.
         */
        fun arcOf(edge: Edge, within: Double = 0.0): Circle? =
            edge.curve as? Circle ?: edge.takeIf { it.curve is BSplineCurve }?.let { splineArc(it, within) }

        /**
         * The circle the spline [edge] lies on, as nearly as a file writes one, or within [within] where it laid the
         * spline no nearer; null where it lies on none, as a straight one.
         */
        private fun splineArc(edge: Edge, within: Double): Circle? {
            val points = pointsOf(edge)
            val (a, b, c) = Triple(points.first(), points[ARC_SAMPLES / 2], points.last())
            if (((b - a) cross (c - a)).length <= ON_ARC * a.distanceTo(c) * a.distanceTo(c)) return null
            val circle = circleThrough(a, b, c)
            val off = maxOf(ON_ARC * circle.radius, within)
            return circle.takeIf { points.all { abs(it.distanceTo(circle.frame.origin) - circle.radius) <= off } }
        }

        /** The angle [edge], an arc of [circle], turns through. */
        private fun sweepOf(edge: Edge, circle: Circle): Double = if (edge.curve is Circle) {
            abs(edge.end - edge.start)
        } else {
            val (from, to) = (edge.startVertex.position - circle.frame.origin) to (edge.endVertex.position - circle.frame.origin)
            acos(((from dot to) / (from.length * to.length)).coerceIn(-1.0, 1.0))
        }

        /** [face], on [pipe] and with no arc, as one: its ball the pipe's, outside where the face faces away from the spine at [at]. */
        private fun piped(face: Face, pipe: Pipe, at: Vec3): Swept {
            val out = at - pipe.spine.point(pipe.spine.parameter(at))
            return Swept(pipe.radius, emptySet(), NO_SWEEP, (out dot face.normalAt(at)) > 0.0)
        }

        /** How many pieces a spline is looked at in, to tell whether it lies on a circle. */
        private const val ARC_SAMPLES = 8

        /** How far off its circle, as a share of the radius, a spline's point may lie for it to be the circle's arc. */
        private const val ON_ARC = 1e-6

        /** The sweep of a pipe with no arc to read it from. */
        const val NO_SWEEP = Double.NaN

        /** How far from the line to its arc's centre, as a sine, a file's fitted face's normal may point along an end. */
        private const val SQUARE = 1e-2

        /** How far apart two radii may be, as a share of either, for their arcs to be sections of one ball: as nearly as a file writes an arc as a spline. */
        private const val RADII = 1e-5
    }
}

/**
 * The fillets [faces] closed up along their [rails], every face keeping its surface: the faces each rounded meet again
 * where it was.
 */
internal class Unrounding(private val faces: Set<FaceName>, private val rails: Set<Edge>) : SurfaceMove {
    override val railOf: (Face, Edge) -> Boolean get() = { _, edge -> edge in rails }

    /**
     * A cone that ends at its widest on a fillet that comes off, along one of the fillet's rails, is a face the fillet
     * rounds, as a drafted bore under its rim's round or a bottle's shoulder cones either side of their round are: it
     * stays. Only a cone the fillet's end runs round, as a chamfer's turn about a rounded upright, closes with it.
     */
    override val keepsRounded: Boolean get() = true

    override fun surfaceOf(face: Face): Surface = face.surface

    override fun distanceOf(face: Face): Double = 0.0

    override fun closesUp(face: Face): Boolean = face.name in faces

    override val closing: Boolean get() = true

    /** A smooth edge between faces that keep their surfaces keeps its curve. */
    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve = edge.curve
}

/**
 * Whether an edge of [body] lies between two faces one of [chain]'s fillets rounds: one the chain will blend, so
 * that a point of an edge there is no corner of its own but where the blend runs on through.
 */
private fun rounding(body: Body, chain: List<Round>): (Edge) -> Boolean {
    val pairs = chain.flatMap { it.pairs() }.mapTo(HashSet()) { (a, b) -> setOf(a, b) }
    val faces = facesOfEdges(body)
    return { edge -> faces[edge].orEmpty().mapTo(HashSet()) { it.name } in pairs }
}
