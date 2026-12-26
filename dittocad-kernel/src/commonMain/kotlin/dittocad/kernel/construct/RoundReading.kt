package dittocad.kernel.construct

import dittocad.kernel.blend.Blends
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
import dittocad.kernel.geometry.Plane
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
import dittocad.kernel.topology.Answers
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FIT_MARGIN
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import dittocad.kernel.topology.renamedFrom
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sqrt

/** How a body's fillets are read: each face that is a round, the chain it runs on into and the faces it rounds between. */
internal object RoundReading {
    /**
     * The fillets of [body], those along curved edges among them where [swept]: read once for the body at that
     * tolerance ([Body.roundsRead]), whoever asks. Taking a file's blends off one by one, the blend tried, the delete
     * that takes a chamfer off and the next try each asked the same solid's fillets anew.
     */
    fun of(body: Body, tolerance: Tolerance, swept: Boolean): List<Round> = body.roundsRead.of(tolerance.apartFromEdit to swept) {
        RoundWork.readings++
        Seen(facesOfEdges(body), tolerance.apartFromEdit, swept).let { seen ->
            val each = body.faces.mapNotNull { face -> roundOf(seen, face)?.let { face to it } }
            RoundsRead(overRibs(seen, each.map { it.second }), each)
        }
    }.rounds

    /**
     * [rounds] with each piece of a round over a rib exactly as wide as it read as what it rounds: a piece with no side
     * of its own across the rib's top, read as rounding wall to wall, rounds the walls it runs into against the top
     * that a piece of its chain with that side has ([outerOf]): both walls where it runs into both, as two fillets in
     * one, or the one it runs into where a file parted the round along its crest.
     */
    private fun overRibs(seen: Seen, rounds: List<Round>): List<Round> {
        val ribs = rounds.filter { it.sides.first.size == 2 && it.sides.second.size == 1 }.associateBy { it.chain }
        if (ribs.isEmpty()) return rounds
        return rounds.map { round ->
            val rib =
                ribs[round.chain]?.takeIf { rib ->
                    round.sides.first.size == 1 && round.sides.first + round.sides.second == rib.sides.first
                }
                    ?: return@map round
            val walls = round.rails.flatMapTo(LinkedHashSet()) { rail ->
                seen.neighbours[rail].orEmpty().map { it.name }.filter { it in rib.sides.first }
            }
            when (walls.size) {
                2 -> Round(round.face, rib.sides, rib.arc, round.rails, round.chain)
                1 -> Round(round.face, walls to rib.sides.second, round.arc, round.rails, round.chain)
                else -> round
            }
        }
    }

    /** [face] of [body] as a fillet, one along a curved edge among them, or null where it is not one. */
    fun roundOf(body: Body, face: FaceName, tolerance: Tolerance): Round? {
        val at = body.faceCalled(face) ?: return null
        // Read already with every fillet of the body, along curved edges too, as a file's are when its blends are found.
        val asked = tolerance.apartFromEdit
        val whole = body.roundsRead.kept(asked to true)
        // A body renamed, as each part that holds a file's solid renames it into the part, asks the solid: read once there.
        val source = body.renamedFrom
        return when {
            whole != null -> whole.at(at)
            source != null -> renamedRoundOf(source, body, at, asked)
            else -> roundAlone(body, at, asked)
        }
    }

    /** [Rounds.endToEndRun]. */
    fun endToEndRun(body: Body, face: FaceName, tolerance: Tolerance, fitted: Boolean): Set<FaceName> =
        runOf(body, face, tolerance) { of, a, b, edge ->
            val rolled = fitted || listOf(a, b).none { of.faceCalled(it.face)?.surface is BSplineSurface }
            (fitted && runsOn(of, a, b, edge)) || (rolled && abs(a.radius - b.radius) <= tolerance.linear && endToEnd(a, b, edge))
        }

    /** The fillets of [face]'s chain reached from it across edges where [on] says one carries the next on, [face] among them. */
    private fun runOf(body: Body, face: FaceName, tolerance: Tolerance, on: (Body, Round, Round, Edge) -> Boolean): Set<FaceName> {
        val at = roundOf(body, face, tolerance) ?: return emptySet()
        val rounds = at.chain.associateWith { if (it == face) at else roundOf(body, it, tolerance) }
        val run = LinkedHashSet(setOf(face))
        val open = ArrayDeque(run)
        while (open.isNotEmpty()) {
            val round = rounds[open.removeFirst()] ?: continue
            val own = body.faceCalled(round.face) ?: continue
            own.edges.forEach { edge ->
                val next = body.facesOn(edge).firstOrNull { it !== own }?.let { rounds[it.name] } ?: return@forEach
                if (on(body, round, next, edge) && run.add(next.face)) open += next.face
            }
        }
        return run
    }

    private fun beside(one: Round, other: Round): Boolean = other.face in one.sides.first || other.face in one.sides.second

    /** Whether the fillets [a] and [b] of [body] run on into each other across [edge]: smoothly, neither a side of the other. */
    private fun runsOn(body: Body, a: Round, b: Round, edge: Edge): Boolean {
        val (one, other) = listOf(a, b).map { body.faceCalled(it.face) ?: return false }
        return !beside(a, b) && !beside(b, a) && one.normalAtMiddleOf(edge).distanceTo(other.normalAtMiddleOf(edge)) <= FITTED
    }

    /**
     * Whether the fillets [a] and [b] lie as one fillet's pieces end to end across [edge]: an end of both and a rail of
     * neither, rolled the same way round, neither a side of the other. They may meet smoothly or in a mitre.
     */
    private fun endToEnd(a: Round, b: Round, edge: Edge): Boolean =
        a.arc.convex == b.arc.convex && edge !in a.rails && edge !in b.rails && !beside(a, b) && !beside(b, a)

    /** [at] of [body] as a fillet, read from its neighbours alone: kept with the face for a body that holds it so. */
    private fun roundAlone(body: Body, at: Face, tolerance: Tolerance): Round? {
        val facesOf = facesOfEdges(body)
        at.roundRead?.takeIf { it.holdsIn(body, facesOf, tolerance) }?.let { return it.round }
        val asked = LinkedHashMap<Edge, List<Face>>()
        val telling = object : Map<Edge, List<Face>> by facesOf {
            override fun get(key: Edge): List<Face>? = facesOf[key].also { asked[key] = it.orEmpty() }
        }
        return roundOf(Seen(telling, tolerance, swept = true), at).also { at.roundRead = Read(it, tolerance, asked, body) }
    }

    /** [face] of [renamed], [source] with its faces renamed, as a fillet: the source's face as one, read there, renamed. */
    private fun renamedRoundOf(source: Body, renamed: Body, face: Face, tolerance: Tolerance): Round? {
        val read = roundOf(source, source.faces[renamed.faces.indexOfFirst { it === face }].name, tolerance) ?: return null
        val names = source.faces.indices.associate { source.faces[it].name to renamed.faces[it].name }
        val named = { was: Set<FaceName> -> was.mapTo(LinkedHashSet()) { names.getValue(it) } }
        return Round(
            names.getValue(read.face),
            named(read.sides.first) to named(read.sides.second),
            read.arc,
            read.rails,
            named(read.chain),
        )
    }

    /**
     * A face read as a fillet, [round], at [tolerance], with the faces beside each edge the reading [asked] of: a body that
     * holds the face, and the same faces beside each of those edges, as a move keeps what it does not reach, reads it so.
     */
    internal class Read(val round: Round?, private val tolerance: Tolerance, asked: Map<Edge, List<Face>>, body: Body) {
        // The edges asked of and the faces beside each, side by side: the faces' lists are the body's own, shared, and a
        // map and a set of them per face read took 17 MB of the RC buggy's at rest (2026-12-02).
        private val edges: Array<Edge> = asked.keys.toTypedArray()
        private val beside: Array<List<Face>> = Array(edges.size) { asked.getValue(edges[it]) }

        /** The faces beside the edges asked of. */
        val faces: Set<Face> get() = beside.flatMapTo(LinkedHashSet()) { it }

        // Told by its answers ([Body.Descent]), which hold nothing of the body itself.
        @Volatile
        private var heldIn: Answers = body.answers

        fun holdsIn(body: Body, facesOf: Map<Edge, List<Face>>, tolerance: Tolerance): Boolean {
            if (tolerance != this.tolerance) return false
            val held = heldIn
            if (held === body.answers) return true
            val descent = body.descent
            if (descent != null && descent.from === held && beside.none { faces -> faces.any { it in descent.gone } }) return true
            return edges.indices.all { at ->
                RoundWork.edgesRechecked++
                sameFaces(facesOf[edges[at]].orEmpty(), beside[at])
            }.also { if (it) heldIn = body.answers }
        }

        private fun sameFaces(now: List<Face>, then: List<Face>) = now.size == then.size && now.indices.all { now[it] === then[it] }
    }

    /**
     * How a body is looked at for its fillets, once for all its faces: the faces either side of each edge, how closely
     * it is made, and whether fillets along curved edges ([swept]) are looked for too. What each face is, a fillet along
     * a curved edge or a ball or neither, is the face's own, worked out once whichever bodies hold it.
     */
    private class Seen(val neighbours: Map<Edge, List<Face>>, val tolerance: Tolerance, val swept: Boolean) {
        private val read = LinkedHashMap<Face, Swept?>()

        /**
         * [face] as a fillet along a curved edge, if such are looked for and it is one ([readAmongNeighbours]), asked
         * of each face again and again as chains are followed.
         */
        fun sweptOf(face: Face): Swept? = read.remembered(face) { readAmongNeighbours(face) }

        // Each face read as a fillet among a chain, with the pieces of its own surface among it in the chain's order:
        // its rails are found piece by piece, and its sides told from its first rail. The rest of the chain counts
        // only by what it holds.
        private val rounds = LinkedHashMap<Triple<Face, Int, List<Face>>, Round?>()

        // Whether a face runs on into the chain of one beside it across their edge, whichever face's chain is followed.
        private val meeting = LinkedHashMap<Triple<Face, Edge, Face>, Meets>()

        fun meets(member: Face, other: Face, edge: Edge, ask: () -> Meets): Meets = meeting.getOrPut(Triple(member, edge, other), ask)

        // Each chain asked among, numbered by what it holds, and the last asked, with its names and each surface's
        // pieces in its order: a chain's faces are each asked among the same chain in turn.
        private val chainNumbers = LinkedHashMap<Set<Face>, Int>()
        private var lastChain: Pair<Set<Face>, Among>? = null

        private class Among(val number: Int, val names: Set<FaceName>, val pieces: Map<Pair<Surface, Boolean>, List<Face>>)

        private fun among(chain: Set<Face>): Among = lastChain?.takeIf { it.first === chain }?.second
            ?: Among(
                chainNumbers.getOrPut(chain) { chainNumbers.size },
                chain.names(),
                chain.groupBy { it.surface to it.forward },
            ).also { lastChain = chain to it }

        /** [face] read as a fillet of the faces [chain] it runs on into, by [read], once for each chain it is asked among. */
        fun roundIn(face: Face, chain: Set<Face>, read: () -> Round?): Round? {
            val among = among(chain)
            val pieces = among.pieces[face.surface to face.forward].orEmpty()
            return rounds.remembered(Triple(face, among.number, pieces), read)
                ?.let { Round(it.face, it.sides, it.arc, it.rails, among.names) }
        }

        /**
         * [face] as a fillet along a curved edge, worked out once for the face among the same faces across its edges,
         * at the same tolerance, whichever body holds them: each step of a move looks at the body it moves from anew.
         */
        private fun readAmongNeighbours(face: Face): Swept? = if (!sweepable(face.surface)) {
            // Read by arcs or by rolling only on a spline or a pipe: no face beside another is asked of.
            null
        } else {
            face.sweptAmong.of(Triple(face.edges.map { neighbours[it].orEmpty() }, tolerance, swept)) { readOf(face) }
        }

        private fun sweepable(surface: Surface) = surface.splineBase != null || (surface as? Pipe)?.varies == false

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
            return read?.takeIf { railsBeside(face, it) == RAILS }
                ?: read?.let { crossEnded(face, it) }
                ?: rolledOf(face)
                ?: read?.let { slantEnded(face, it) }
                ?: read
        }

        /**
         * [read] with any edge running across [face]'s sweep added to its ends: a file's fillet whose other end meets
         * another fillet along a slanted ellipse or spline instead of a circle.
         */
        private fun crossEnded(face: Face, read: Swept): Swept? {
            val surface = face.surface.takeIf { it.splineBase != null && read.ends.isNotEmpty() } ?: return null
            val extra = face.edges.filter { edge ->
                if (edge in read.ends || neighbours[edge].orEmpty().any { (it.strays[edge] ?: 0.0) > LOOSEST_FIT }) return@filter false
                val mid = surface.point(surface.parameters(face.justInside(edge, tolerance)))
                val bend = surface.bending(mid)
                val way = edge.curve.derivative((edge.start + edge.end) / 2.0).normalized()
                val across = face.normalAt(mid) cross bend.along
                bend.runs && abs(way dot across) >= ALONG
            }
            if (extra.isEmpty()) return null
            val wider = Swept(read.radius, read.ends + extra, read.sweep, read.convex, read.rolls)
            return wider.takeIf { railsBeside(face, it) == RAILS }
        }

        /**
         * [read] with each edge of [face] that is no rail of it added to its ends, however it runs across: where a smaller
         * round, laid over the end of [face], fades out along it, that one runs as smoothly into it as the faces it rounds
         * do. Those the ball touches where it stands at an end of [face], in the middle of the arc there, are its rails, and
         * the smaller rounds it stands clear of there are ends. Null where it is clear of any other face there or stands in
         * one, which it can have rolled past in no fillet, and where every edge is a rail so, or too few are.
         */
        private fun slantEnded(face: Face, read: Swept): Swept? {
            val stands = read.ends.mapNotNull { end -> arcOf(end)?.frame?.origin }
            val near = GREAT * read.radius
            val others = face.edges.filter { edge ->
                val beside = neighbours[edge].orEmpty().firstOrNull { it !== face }
                if (edge in read.ends || beside == null) return@filter false
                val off = stands.map { abs(beside.surface.signedDistance(it)) - read.radius }
                if (off.any { abs(it) <= near }) return@filter false
                val size = (beside.surface as? Cylinder)?.radius ?: beside.swept?.radius
                if (off.any { it < 0.0 } || size == null || size >= read.radius - near) return null
                true
            }
            if (stands.isEmpty() || others.isEmpty()) return null
            return Swept(read.radius, read.ends + others, read.sweep, read.convex, read.rolls)
                .takeIf { railsBeside(face, it) == RAILS }
        }

        /** How many edges of [face], [read] so, are no ends and run smoothly into a face beside it, as a fillet's rails do. */
        private fun railsBeside(face: Face, read: Swept): Int = face.edges.count { edge ->
            edge !in read.ends && neighbours[edge].orEmpty().any { it !== face && fitted(face, it, edge) }
        }

        private fun fitted(a: Face, b: Face, edge: Edge): Boolean = a.normalAtMiddleOf(edge).distanceTo(b.normalAtMiddleOf(edge)) <= FITTED

        /**
         * [face] as a round a ball rolled between two faces leaves, where it ends across at a slant and so on no section
         * of the ball, as a file's round between a flared rim and a wall ends where the rounds of the corners meet it (cut
         * bench cup), or where a later cut ends it: its two rails run along it, the way it bends least, each smoothly into
         * a face beside it. Its radius is the one at which the ball touching both faces passes through its middle, not how
         * sharply its spline bends there, which a file's fit leaves a few hundredths off; and at every point of it that
         * ball passes as nearly as the file laid the face against those beside it. Its other edges are its ends. Null for
         * any other face.
         */
        private fun rolledOf(face: Face): Swept? {
            val surface = face.surface
            val edges = face.loops.singleOrNull()?.takeIf { sweepable(surface) }?.coedges?.map { it.edge } ?: return null
            val onFace = { p: Vec3 -> surface.point(surface.parameters(p)) }
            val middle = onFace(edges.map { it.midpoint }.reduce(Vec3::plus) / edges.size.toDouble())
            val about = surface.bending(middle).takeIf { it.runs && it.sharpest != 0.0 }?.let { 1.0 / abs(it.sharpest) }
            // Its rails are looked for only where it bends as a round does.
            val rails = about?.let { railsOf(face, edges, onFace) }
            if (about == null || rails == null) return null
            val (a, b) = rails.map { it.first().second.surface }
            // A round on an outside edge has its middle line inside, against its normal.
            val convex = abs(abs(a.signedDistance(middle - face.normalAt(middle) * about)) - about) <
                abs(abs(a.signedDistance(middle + face.normalAt(middle) * about)) - about)
            val inward = { p: Vec3 -> if (convex) -face.normalAt(p) else face.normalAt(p) }
            val ball = BallBetween(a, b, tolerance.linear)
            val within = maxOf(tolerance.linear, edges.maxOf(::looseness))
            // Each point is found on it, with its normal, only once those before it roll: most faces asked are no round,
            // and a few points tell. Each radius is asked once.
            val along = edges.flatMap { edge ->
                (0..ROLL_SAMPLES).map { lazy { onFace(edge.curve.point(edge.start + (edge.end - edge.start) * it / ROLL_SAMPLES)) } }
            }
            val points = (listOf(lazyOf(middle)) + along).map { p -> lazy { p.value to inward(p.value) } }
            val rolls = RollsAt { r ->
                points.all { (it.value.let { (p, way) -> ball.off(p, way, r) } ?: Double.POSITIVE_INFINITY) <= within }
            }
            val sweep =
                acos((face.normalAtMiddleOf(rails[0].first().first) dot face.normalAtMiddleOf(rails[1].first().first)).coerceIn(-1.0, 1.0))
            val ends = edges.toSet() - rails.flatten().map { it.first }.toSet()
            val radius = ball.radiusThrough(middle, inward(middle), about)
            return radius?.let { Swept(it, ends, sweep, convex, rolls) }?.takeIf { rolls(it.radius) }
        }

        /**
         * Those of [edges] that run along [face], the way it bends least, each smoothly into another face, with that face:
         * the ones along either side of it, several where a file wrote the surface there in pieces; null where they run
         * not along two surfaces. [onFace] gives the point of the face nearest another.
         */
        private fun railsOf(face: Face, edges: List<Edge>, onFace: (Vec3) -> Vec3): List<List<Pair<Edge, Face>>>? {
            val rails = edges.mapNotNull { edge ->
                val beside = neighbours[edge].orEmpty().firstOrNull { it !== face } ?: return@mapNotNull null
                val way = edge.curve.derivative((edge.start + edge.end) / 2.0).normalized()
                val least = face.surface.bending(onFace(edge.midpoint)).along
                (edge to beside).takeIf { fitted(face, beside, edge) && abs(way dot least) >= ALONG }
            }
            val alike = { one: Pair<Edge, Face>, other: Pair<Edge, Face> ->
                // Asked where the one surface is, not on the edge, which a file may lay a little off it.
                val on = one.second.surface.let { it.point(it.parameters(one.first.midpoint)) }
                one.second.surface.coincidesWith(other.second.surface, tolerance, on)
            }
            val near = rails.filter { alike(it, rails.first()) }
            val far = rails - near.toSet()
            return listOf(near, far).takeIf { far.isNotEmpty() && far.all { alike(it, far.first()) } }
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
            abs(otherRadius - radius) <= Rounds.RADII * radius || ofRadius(other, radius) || ofRadius(face, otherRadius)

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
     * runs smoothly into a fillet along each, as a fillet does into its sides, and is told from one by that. A side
     * that runs smoothly into [face] but not into the face across it, as a gear's root rounding a file wrote a few
     * degrees off its flank, is still a smaller round of [face]'s edge: the narrow root between two such is the gear's
     * root circle, not a fillet of them.
     */
    private fun wallBetween(seen: Seen, face: Face, round: Round): Boolean {
        val beside = face.edges.flatMap { seen.neighbours[it].orEmpty() }.filter { it !== face }.distinct()
        val rounding = { names: Set<FaceName> ->
            beside.filter { it.name in names }.all { side ->
                roundIn(seen, side, setOf(side))?.let {
                    it.radius < round.radius &&
                        (face.name in it.sides.first || face.name in it.sides.second)
                } ?: smallerAlong(face, side, round.radius)
            }
        }
        return rounding(round.sides.first) && rounding(round.sides.second)
    }

    /** Whether [side] is a cylinder or a torus of a radius under [radius] running smoothly into [face] along each edge they share. */
    private fun smallerAlong(face: Face, side: Face, radius: Double): Boolean {
        val shared = face.edges.filter { it in side.edges }
        return (radiusOf(side.surface) ?: return false) < radius && shared.isNotEmpty() && shared.all { smooth(face, side, it) }
    }

    /** [face] as a fillet of the faces [chain] it runs on into: rails on the faces outside it alone. */
    private fun roundIn(seen: Seen, face: Face, chain: Set<Face>): Round? = seen.roundIn(face, chain) {
        RoundWork.roundsIn++
        seen.sweptOf(face)?.let { sweptIn(seen, face, it, chain) } ?: turnedIn(seen, face, chain)
    }

    /** [face], a cylinder or a torus, as a fillet of the faces [chain] it runs on into. */
    private fun turnedIn(seen: Seen, face: Face, chain: Set<Face>): Round? {
        val (neighbours, tolerance) = seen.neighbours to seen.tolerance
        val radius = radiusOf(face.surface) ?: return null
        val railed = railsOf(seen, face, chain)
        val (near, far) = sidesOf(face, railed) ?: seen.takeIf { it.swept }?.let { outerOf(face, railed) } ?: return null
        val sides = near.map { it.second.name }.toSet() to far.map { it.second.name }.toSet()
        val supports = sides.first + sides.second
        // A face across the edge from both rails' faces is a hole or a pin's own wall between two rounds, not a round. An
        // edge along where a rail runs is none: a later face cut the rail there, as the flat end of a later round that
        // stops on this one does.
        val railAt = listOf(near.first(), far.first()).map { sectionOf(face, it.first) }
        val onRail = { edge: Edge -> runsAlong(seen, face.surface, edge) && railAt.any { sectionOf(face, edge).distanceTo(it) <= SIDE } }
        val across = face.edges.filter { edge ->
            !onRail(edge) && neighbours[edge]?.none { it !== face && (it.name in supports || it in chain) } ?: true
        }
        val sweep = acos((sectionOf(face, near.first().first) dot sectionOf(face, far.first().first)).coerceIn(-1.0, 1.0))
        // An outside edge's round faces away from the axis its arc turns about: its own surface's normal, unturned.
        return Round(face.name, sides, Arc(radius, sweep, face.forward), railed.map { it.first }.toSet(), chain.names()).takeIf {
            val short = across.any { it.curve is Line && radius > it.length(tolerance) }
            sides.first.none { it in sides.second } && (!short || cappedBetween(face, near, far, across))
        }
    }

    private fun cappedBetween(face: Face, near: List<Pair<Edge, Face>>, far: List<Pair<Edge, Face>>, across: List<Edge>): Boolean {
        if (face.surface !is Cylinder) return false
        fun ends(side: List<Pair<Edge, Face>>) = side.filter { (edge, wall) -> wall.surface is Plane && edge.curve is Line }
            .flatMapTo(LinkedHashSet()) { (edge, _) -> listOf(edge.startVertex, edge.endVertex) }
        val first = ends(near)
        val second = ends(far)
        return across.any { edge ->
            edge.curve is Circle && edge.end - edge.start < kotlin.math.PI &&
                ((edge.startVertex in first && edge.endVertex in second) || (edge.endVertex in first && edge.startVertex in second))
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
        val normal = face.normalAtMiddleOf(edge)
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
                ?.takeIf { face.normalAtMiddleOf(edge).distanceTo(it.normalAtMiddleOf(edge)) <= FITTED }
                ?.let { edge to it }
        }
        val (near, far) = railed.takeIf { it.size == 2 && it.first().second !== it.last().second }?.let { listOf(it.take(1), it.drop(1)) }
            ?: sidesBetweenEnds(seen, face, swept, chain)
            ?: splitRails(face, railed)
            ?: return null
        // A pipe with no arc turns through the angle between its faces' normals at its rails.
        val sweep = swept.sweep.takeUnless { it.isNaN() }
            ?: acos((face.normalAtMiddleOf(near.first().first) dot face.normalAtMiddleOf(far.first().first)).coerceIn(-1.0, 1.0))
        val arc = Arc(swept.radius, sweep, swept.convex)
        val sides = near.mapTo(LinkedHashSet()) { it.second.name } to far.mapTo(LinkedHashSet()) { it.second.name }
        return Round(face.name, sides, arc, (near + far).mapTo(LinkedHashSet()) { it.first }, chain.names())
            .takeIf { sides.first.none(sides.second::contains) }
    }

    // An oblique end need not be a section circle. Each support must occupy a single run round the loop.
    private fun splitRails(face: Face, rails: List<Pair<Edge, Face>>): List<List<Pair<Edge, Face>>>? {
        if (rails.size <= 2) return null
        val loop = face.loops.singleOrNull()?.coedges ?: return null
        val across = rails.toMap()
        if (loop.count { it.edge in across } != rails.size) return null
        val runs = loop.indices.mapNotNull { i ->
            val previous = loop[if (i == 0) loop.lastIndex else i - 1]
            across[loop[i].edge]?.takeUnless { it === across[previous.edge] }
        }
        if (runs.size != 2 || runs.first() === runs.last()) return null
        return rails.groupBy { it.second }.values.toList()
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
     * mitre, and the balls of that radius where three meet, each fillet a round of the faces outside them and each ball
     * wholly among them. One met that is neither is left out, with what is met past it alone; [face] alone where it is
     * neither itself.
     */
    private fun chainOf(seen: Seen, face: Face): Set<Face> {
        val radiusOf = { other: Face -> seen.sweptOf(other)?.radius ?: radiusOf(other.surface) }
        val radius = radiusOf(face) ?: return setOf(face)
        val sameRadius = { other: Face ->
            (radiusOf(other) ?: seen.ballOf(other)?.radius)?.let { seen.alike(face, radius, other, it) } ==
                true
        }
        val left = LinkedHashSet<Face>()
        while (true) {
            val chain = grown(seen, face) { it !in left && sameRadius(it) }
            val strangers = chain.filterNot { heldBy(seen, it, chain) }
            if (strangers.isEmpty()) return chain
            if (face in strangers) return setOf(face)
            left += strangers
        }
    }

    /** Whether [member] of [chain] is a part of its fillet: a ball among the fillets it turns, or a round of the faces outside. */
    private fun heldBy(seen: Seen, member: Face, chain: Set<Face>): Boolean = if (seen.ballOf(member) !=
        null
    ) {
        ballAmong(seen, member, chain)
    } else {
        roundIn(seen, member, chain) != null || cutIn(seen, member, chain)
    }

    /**
     * The faces [face] runs on into, itself among them, round by round: each round every face of the radius beside a
     * member ([alike]) joins that runs on into it ([meets]). That is asked once of each member, but where it runs on only
     * if it is a fillet among the chain so far, which is asked again each round as the chain grows. The faces join in
     * the order every member's edges are asked.
     */
    private fun grown(seen: Seen, face: Face, alike: (Face) -> Boolean): Set<Face> {
        val beside = LinkedHashMap<Face, List<Pair<Face, Meets>>>()
        var found: Set<Face> = linkedSetOf(face)
        while (true) {
            val next = LinkedHashSet(found)
            for (member in found) {
                val runOn = beside.getOrPut(member) {
                    member.edges.flatMap { edge ->
                        seen.neighbours[edge].orEmpty().filter { it !== member && alike(it) }
                            .map { it to seen.meets(member, it, edge) { meets(seen, member, it, edge) } }
                            .filter { it.second != Meets.NO }
                    }
                }
                runOn.filter { (other, way) -> other !in found && (way == Meets.YES || roundIn(seen, other, found + other) != null) }
                    .forEach { next += it.first }
            }
            if (next.size == found.size) return found
            found = next
        }
    }

    /** Whether a face runs on into a fillet's chain across an edge of one of its members ([meets]). */
    private enum class Meets { YES, NO, IF_ROUND }

    /**
     * Whether [other], across [edge] from [member] of a fillet's chain and of its radius, runs on into it whatever the
     * chain is, never, or only where it is a fillet among the chain with it ([Meets.IF_ROUND]): fillets meet each other
     * smoothly at a ball, or at a mitre where an edge between them stays sharp; a hole of their radius crossing one is
     * no fillet, and no part of them.
     */
    private fun meets(seen: Seen, member: Face, other: Face, edge: Edge): Meets = when {
        // One along a curved edge runs on across its ends, or in a mitre along an edge that is no rail of either, as
        // the one over a round meets the next where the faces under them cross: a fillet it runs out on along its side
        // is one it rounds.
        seen.sweptOf(member) != null || seen.sweptOf(other) != null -> when {
            listOf(member, other).all { endOf(seen, it, edge) } || endsOnBall(seen, member, other, edge) -> Meets.YES
            !fitted(seen, member, other, edge) && listOf(member, other).none { railOf(seen, it, edge) } -> Meets.IF_ROUND
            else -> Meets.NO
        }
        // Two pieces of one fillet a file parted along a line of it, each running into one side.
        piecesOf(seen, member, other, edge) -> Meets.YES
        // Two that touch along a rail of either, as an inside round running out on an outside one, round different edges.
        listOf(member, other).any { either -> runsAlong(seen, either.surface, edge) } -> Meets.NO
        smooth(member, other, edge) -> Meets.YES
        seen.ballOf(other) == null -> Meets.IF_ROUND
        else -> Meets.NO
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
        val normal = ball.normalAtMiddleOf(edge)
        seen.neighbours[edge].orEmpty().all { it === ball || it in chain || normal.distanceTo(it.normalAtMiddleOf(edge)) <= FITTED }
    }

    /** Whether one of [a] and [b] is a ball the other, a round, ends on across [edge], the two meeting smoothly there. */
    private fun endsOnBall(seen: Seen, a: Face, b: Face, edge: Edge): Boolean {
        val (balls, others) = listOf(a, b).partition { seen.ballOf(it) != null }
        return balls.isNotEmpty() && others.all { endOf(seen, it, edge) } && fitted(seen, a, b, edge)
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
        a.normalAtMiddleOf(edge).distanceTo(b.normalAtMiddleOf(edge)) <= FITTED
    } else {
        smooth(a, b, edge)
    }

    fun smooth(a: Face, b: Face, edge: Edge): Boolean = a.normalAtMiddleOf(edge).distanceTo(b.normalAtMiddleOf(edge)) <= SMOOTH

    private fun Edge.length(tolerance: Tolerance): Double =
        startVertex.position.distanceTo(endVertex.position).takeIf { it > tolerance.linear }
            ?: Double.POSITIVE_INFINITY

    /** How far apart two unit normals may be along the rail of a fillet a file fitted a B-spline to. */
    private const val FITTED = 1e-2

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

    /** How far apart the normals of two rails on one side of a fillet may be, as unit vectors. */
    private const val SIDE = 1e-6

    /** The places of its section a face that is two fillets in one has rails at: either end of it and the middle. */
    private const val DOUBLE = 3

    /** Where round its spine a contact curve is asked for its place, to tell a circle round the axis from any other. */
    private val TURNS = listOf(0.0, 1.0, 2.0, 4.0)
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

/** The faces [face]'s last reading as a fillet ([Rounds.roundOf]) looked at, the face with them: none where it was never read. */
fun facesReadAsRound(face: Face): Set<Face> = face.roundRead?.faces?.let { it + face }.orEmpty()

/**
 * A body's fillets as read for it whole ([RoundReading.of]): [rounds], each piece over a rib read as what it rounds, and
 * [each] face that is a round as that face alone reads, so a face asked about after ([RoundReading.roundOf]) is not
 * read again.
 */
internal class RoundsRead(val rounds: List<Round>, private val each: List<Pair<Face, Round>>) {
    private val byFace: Map<Face, Round> by lazy { each.toMap() }

    /** [face] as a fillet, or null where it is none. */
    fun at(face: Face): Round? = byFace[face]
}
