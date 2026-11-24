package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over

/**
 * A fillet a later face cut along its side: a run of its pieces rounds one face along one rail, the face it rounded on
 * its other side cut away with the rest of it. Taken off, as Delete with heal does in every CAD program, the face it
 * still rounds carries on as its own surface across where the run stood, out to where it leaves the body, and what
 * stood on the run goes with it: no face is made where the cut-away one stood, and no face is bent. The run comes off
 * as a solid cut from the body: on the far side of that face, beside the faces the rest of the chain rounds into it,
 * between each piece's ends and past its rail. The rest of the chain is left ending where the run began, its faces and
 * the ends the cut leaves there to close as any fillet does.
 */
internal object CutRuns {
    /** [body] with the run cut off, and the faces left to close: the rest of [closing] and the ends the cut left. */
    class Cut(val body: Body, val closing: Set<FaceName>)

    /**
     * The cut run of the chain [closing] off [body], [rounds] its pieces that still round two faces; null where it has
     * no run that rounds one face alone, or the run is not one this way takes off: one flat face rounded along it, flat
     * faces the rest rounds beside it, and each piece's ends sections of the fillet.
     */
    fun of(body: Body, rounds: List<Round>, closing: Set<FaceName>, tolerance: Tolerance): Cut? {
        val run = Run.of(body, closing, tolerance) ?: return null
        val cutter = run.besideOf(rounds)?.let { beside -> cutterOf(run, beside, rounds.first().radius, tolerance) } ?: return null
        val cut = Booleans.subtract(withoutPointEdges(body, run.worked.linear), cutter, tolerance).orNull() ?: return null
        val named = named(cut, body)
        // What is left of the run, as a file's fitted fillet strays past the faces it rounded, closes with the rest.
        val left = closing + named.faces.map { it.name }.filter { it.value.startsWith(PREFIX) }
        return Cut(named, left.filterTo(HashSet()) { name -> named.faces.any { it.name == name } })
    }

    /**
     * The pieces of the chain [closing] of [body] that round one face alone, each with its rails, and [rounded] that
     * face; [worked] how closely the body is made, a rail no longer than that being a point.
     */
    private class Run(
        val body: Body,
        val closing: Set<FaceName>,
        val users: Map<Edge, List<Face>>,
        val worked: Tolerance,
        val rails: Map<Face, List<Edge>>,
        val rounded: Face,
    ) {
        val pieces: Set<Face> get() = rails.keys

        /**
         * The faces the pieces next to the run round [rounded] into, by [rounds]: they stand beside the run, and stay.
         * Null where one is not flat.
         */
        fun besideOf(rounds: List<Round>): List<Face>? {
            val next = pieces.flatMap { piece -> piece.edges.flatMap { users[it].orEmpty() } }.mapTo(HashSet()) { it.name }
            val names = pieces.mapTo(HashSet()) { it.name }
            val beside = rounds.filter { it.face in next && it.face !in names }.flatMap { round ->
                when (rounded.name) {
                    in round.sides.first -> round.sides.second
                    in round.sides.second -> round.sides.first
                    else -> emptySet()
                }
            }.distinct().map { name -> body.faces.firstOrNull { it.name == name } }
            return beside.filterNotNull().takeIf { faces -> faces.size == beside.size && faces.all { it.surface is Plane } }
        }

        companion object {
            /** The run of [closing] on [body]; null where it has none, or its pieces round more than one face, or one not flat. */
            fun of(body: Body, closing: Set<FaceName>, tolerance: Tolerance): Run? {
                val users = facesOfEdges(body)
                val worked = tolerance.copy(linear = maxOf(tolerance.over(body).linear, body.fit))
                // A piece whose rail on the cut-away face has shrunk to a point, where the cut ran out across it, is of the run.
                val rails = body.faces.filter { it.name in closing && BallAnew.sphereOf(it) == null }
                    .associateWith { piece -> railsOf(piece, users, closing, worked) }
                    .filterValues { railed -> railed.map { it.second }.distinct().size == 1 }
                val rounded = rails.values.flatten().map { it.second }.distinct().singleOrNull()?.takeIf { it.surface is Plane }
                return rounded?.let { Run(body, closing, users, worked, rails.mapValues { (_, railed) -> railed.map { it.first } }, it) }
            }
        }
    }

    /**
     * The solid the [run] comes off by: for each piece, the space on the far side of the face it rounds, on the open
     * side of the faces [beside] it, between its ends and past its rail, reaching beyond the body; null where a piece
     * has no such space.
     */
    private fun cutterOf(run: Run, beside: List<Face>, radius: Double, tolerance: Tolerance): Body? {
        val spaces = run.pieces.map { piece -> spaceOf(run, piece, beside, radius, tolerance) ?: return null }
        return spaces.reduce { all, next -> Booleans.union(all, next, tolerance).orNull() ?: return null }
    }

    /** The space [piece] of the [run] comes off by ([cutterOf]); null where it has none. */
    private fun spaceOf(run: Run, piece: Face, beside: List<Face>, radius: Double, tolerance: Tolerance): Body? {
        val reach = run.body.bounds.size.length * REACH
        val railed = run.rails.getValue(piece)
        val ends = endsOf(piece, run.users, run.closing, run.pieces) ?: return null
        val past = pastRail(piece, railed, run.rounded, radius) ?: return null
        val halves = listOf(outward(run.rounded, railed.first().midpoint)) +
            beside.map { wall -> outward(wall, wall.edges.first().midpoint) } + ends + past
        val blocks = halves.mapIndexed { index, half -> half(half, run.body.bounds.center, reach, "${piece.name.value}~$index", tolerance) }
        return blocks.reduce { space, next -> space?.let { next?.let { Booleans.intersect(space, next, tolerance).orNull() } } }
    }

    /** A half of space: a plane through [at] and the side [normal] points to. */
    private class Half(val at: Vec3, val normal: Vec3)

    /** The edges along which [piece] runs smoothly into a face outside [closing], each with that face: none a point. */
    private fun railsOf(piece: Face, users: Map<Edge, List<Face>>, closing: Set<FaceName>, tolerance: Tolerance): List<Pair<Edge, Face>> =
        piece.edges.filter { it.bounds.size.length > tolerance.linear }.mapNotNull { edge ->
            users[edge].orEmpty().firstOrNull { other ->
                other !== piece && other.name !in closing &&
                    piece.normalAt(edge.midpoint).distanceTo(other.normalAt(edge.midpoint)) <= FITTED
            }?.let { edge to it }
        }

    /** The side of [face], flat, it faces out to, through [at]. */
    private fun outward(face: Face, at: Vec3): Half = Half(at, face.normalAt(at))

    /**
     * The sides of [piece]'s ends that hold it: each end a section of the fillet across it, an arc it shares with the next
     * piece of [closing], or where that piece is no piece of the [run], the middle of it; null where an end is none.
     */
    private fun endsOf(piece: Face, users: Map<Edge, List<Face>>, closing: Set<FaceName>, run: Set<Face>): List<Half>? {
        val inside = piece.edges.map { it.midpoint }.reduce(Vec3::plus) / piece.edges.size.toDouble()
        val sections = piece.edges.mapNotNull { edge ->
            users[edge].orEmpty().firstOrNull { it !== piece && it.name in closing }?.let { edge to it }
        }
        if (sections.size != 2) return null
        return sections.map { (edge, next) ->
            val circle = edge.curve as? Circle ?: return null
            val normal = circle.frame.z.normalized().let { if (((inside - circle.frame.origin) dot it) >= 0.0) it else -it }
            // Where the run ends on a piece that stays, the cut goes on to the middle of that piece, across it: a cut
            // along the section it shares with the run would lie on their edge.
            val into = if (next in run) {
                0.0
            } else {
                next.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }
                    .maxOf { -((it - circle.frame.origin) dot normal) } / 2
            }
            Half(circle.frame.origin - normal * into, normal)
        }
    }

    /**
     * The side of the plane through [piece]'s rails, square to the face [rounded] they run along, that the piece stands
     * on: everything past the rail where the face carries on; null where its rail does not run between two points apart.
     */
    private fun pastRail(piece: Face, rails: List<Edge>, rounded: Face, radius: Double): Half? {
        val ends = rails.flatMap { listOf(it.startVertex.position, it.endVertex.position) }
        val (from, to) = ends.flatMap { a -> ends.map { b -> a to b } }.maxBy { (a, b) -> a.distanceTo(b) }
        val up = rounded.normalAt(rails.first().midpoint)
        val across = ((to - from) cross up).takeIf { it.length > 0.0 }?.normalized() ?: return null
        val off = piece.edges.filterNot { it in rails }.maxBy { edge -> ends.minOf { it.distanceTo(edge.midpoint) } }.midpoint
        val way = if (((off - from) dot across) >= 0.0) across else -across
        // Back from the rail over the open face, where nothing stands: a plane through the rail would graze the rails
        // of the pieces beside it, running on along the same line.
        return Half(from - way * (radius * BACK), way)
    }

    /** The half [half] as a block reaching [reach] from where its plane comes nearest [centre]. */
    private fun half(half: Half, centre: Vec3, reach: Double, name: String, tolerance: Tolerance): Body? {
        val normal = half.normal.normalized()
        val foot = centre - normal * ((centre - half.at) dot normal)
        val x = normal.anyPerpendicular().normalized()
        val profile = Profile.rectangle(reach * 2, reach * 2, Vec2(-reach, -reach))
        return Solids.extrude(profile, Frame(foot, x, normal cross x), reach, "$PREFIX$name", tolerance).orNull()
    }

    /**
     * [cut] with each face under the name of the face of [body] it is, or was made one with: where the cut runs on along
     * a face, carrying it on, the two are one face under that face's name. Those of the cut's own faces that lie on no
     * face of [body] keep its name: the ends it leaves.
     */
    private fun named(cut: Body, body: Body): Body {
        val known = body.faces.mapTo(HashSet()) { it.name }
        val taken = HashSet<FaceName>()
        val faces = cut.faces.sortedBy { face -> if (face.name in known) 0 else 1 }.map { face ->
            val wanted = listOf(face.name).filter { it in known } + face.origins.filter { it in known }.sortedBy { it.value }
            wanted.firstOrNull(taken::add)?.let { Face(face.surface, face.forward, face.loops, it, face.origins + it) } ?: face
        }
        return Body(faces, null)
    }

    /**
     * [body] with each edge no longer than [point], other than a closed one, taken out, its two ends one vertex: a file
     * writes such an edge where a face it cut along ran out to nothing, as the door stop's pocket fillet does where the
     * slope crosses the top of its side wall, and a cut through that place has no edge there to part.
     */
    private fun withoutPointEdges(body: Body, point: Double): Body {
        val points = body.edges.filter { !it.isClosed && it.bounds.size.length <= point }
        if (points.isEmpty()) return body
        val one = HashMap<Vertex, Vertex>()
        fun Vertex.kept(): Vertex = one[this]?.kept() ?: this
        points.forEach { edge ->
            if (edge.startVertex.kept() !==
                edge.endVertex.kept()
            ) {
                one[edge.endVertex.kept()] = edge.startVertex.kept()
            }
        }
        val gone = points.toSet()
        val remade = HashMap<Edge, Edge>()
        fun Edge.kept(): Edge = remade.getOrPut(this) {
            if (startVertex.kept() === startVertex &&
                endVertex.kept() === endVertex
            ) {
                this
            } else {
                Edge(curve, start, end, startVertex.kept(), endVertex.kept())
            }
        }
        return Body(
            body.faces.map { face ->
                val loops = face.loops.map { loop ->
                    Loop(loop.coedges.filter { it.edge !in gone }.map { Coedge(it.edge.kept(), it.forward) })
                }
                Face(face.surface, face.forward, loops, face.name, face.origins)
            },
            body.motion,
        )
    }

    /** How far back from a run's rail its cut starts, as a share of the fillet's radius. */
    private const val BACK = 0.5

    /** How far each half reaches, as a share of the body's size: past every face of it. */
    private const val REACH = 4.0

    /** How far a file's fitted fillet's normal may turn from the face it runs into along a rail, as Rounds reads it. */
    private const val FITTED = 1e-2

    private const val PREFIX = "cut-run:"
}
