package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.runsAlong
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.over
import kotlin.math.abs

/** What the faces of a [RiddenSweep]'s volume are named after: where they lay, where they went, and the sides between. */
private const val VOLUME = "ridden~"
private const val NEAR = "${VOLUME}near."
private const val FAR = "${VOLUME}far."
private const val SIDE = "${VOLUME}side"

/**
 * A flat [face] of [body] moved along its normal with the fillets that go with it ([carriedWith]), by the one volume
 * they sweep together: the faces where they lay, the same faces where they go, and a side risen from each edge round
 * them, on the wall there where it runs on along the move. A fillet between the face and a slanted wall is rolled anew
 * between the two where the face goes, its side on that wall ([RolledSweep]). Added to the body where the face goes out,
 * cut from it where it goes in: whatever else of the body the volume reaches is met as it stands, and no fillet is
 * parted from the face it rounds. A slanted wall with no fillet to the face is stepped to straight.
 */
internal class RiddenSweep(private val body: Body, private val face: Face, private val by: Vec3, asked: Tolerance) {
    private val tolerance = asked.over(body)
    private val normal = face.normalAt(face.edges.first().midpoint)
    private val out = (by dot normal) > 0.0
    private val shift = Transform.translation(by)
    private val vertices = LinkedHashMap<Vertex, Vertex>()
    private val risers = LinkedHashMap<Vertex, Edge>()
    private val edges = LinkedHashMap<Edge, Edge>()
    private val adjoining = LinkedHashMap<FaceName, Face>()

    /** The body with the face and its fillets moved; null where none goes with it, or no sound solid comes of it. */
    fun moved(): Body? {
        if (face.surface !is Plane || (by cross normal).length > tolerance.linear) return null
        // A chamfer round the face goes along though that leaves a step at its end, unless no solid comes of it.
        return sequenceOf(true, false).mapNotNull { stepped ->
            outcomeOf { carriedWith(body, face, by, tolerance, stepped).takeIf(::takesFillets) }.orNull()
        }.distinctBy { it.whole }.firstNotNullOfOrNull(::carriedOut)
    }

    /**
     * The body with the faces [carried] moved, each wall they meet run on to hold the sides there where a sound solid
     * comes of it: a step up from it would lean against it at a shallow edge.
     */
    private fun carriedOut(carried: Carried): Body? {
        val made = { laid: Set<Face> -> outcomeOf { swept(carried, laid) }.orNull()?.let(::joined) }
        return leaning(carried).fold(made(emptySet()) to emptySet<Face>()) { (best, laid), wall ->
            made(laid + wall)?.let { it to laid + wall } ?: (best to laid)
        }.first
    }

    /** The walls that the faces [carried], none made anew, meet and that do not run on along the move, those met along fewest edges first. */
    private fun leaning(carried: Carried): List<Face> {
        if (carried.anew.isNotEmpty()) return emptyList()
        val far = by.normalized() * body.bounds.size.length
        return rims(carried.whole).groupBy { wall(it, carried.whole) }
            .filter { (wall, uses) -> uses.none { wall.surface.runsAlong(far, tolerance, it.edge.midpoint) } }
            .entries.sortedBy { it.value.size }.map { it.key }
    }

    /** Whether the face takes a fillet along, and nothing that turns away from it, which would sweep over a point twice. */
    private fun takesFillets(carried: Carried): Boolean =
        (carried.anew.isNotEmpty() || carried.whole.any { it.surface !is Plane }) && carried.whole.all(::facesTheMove)

    /** What the faces carried sweep, with the walls those [sides] lie on that were met anew, and the edges met anew that lie [loose]. */
    private class Swept(val volume: Body, val sides: Map<FaceName, Face> = emptyMap(), val loose: Map<Edge, Double> = emptyMap())

    /** The body with the volume [swept] joined on; null where the face is no face of what is left, or no sound solid comes of it. */
    private fun joined(swept: Swept): Body? {
        val volume = swept.volume
        // A wall whose freeform surface was run on to hold a side is given that surface too, so the two lie on one.
        val ranOn = swept.sides.mapNotNull { (side, wall) ->
            volume.faceNamed(side)?.surface?.takeIf { it is BSplineSurface && it != wall.surface }
                ?.let { wall to listOf(Face(it, wall.forward, wall.loops, wall.name, wall.origins)) }
        }.toMap()
        val body = if (ranOn.isEmpty()) body else carriedBody(body, ranOn, emptyList())
        val made = (if (out) Booleans.union(body, volume, tolerance) else Booleans.subtract(body, volume, tolerance)).orNull()
        // An edge the file left loose lies as loose where it went.
        val loose = swept.loose + edges.mapNotNull { (edge, went) -> body.strayBy[edge]?.let { went to it } }
        val sound = { left: Body -> BodyCheck.newFindings(left, listOf(body), tolerance, carried = loose).isEmpty() }
        return made?.let { named(it, body) }?.takeIf { it.faceNamed(face.name) != null && sound(it) }
    }

    /** What the faces [carried] sweep, each round made anew where the move leaves it, and the sides at the walls [laid] on them. */
    private fun swept(carried: Carried, laid: Set<Face>): Swept {
        val rounds = carried.anew.mapNotNull { body.faceNamed(it.face) }.toSet()
        val group = carried.whole + rounds
        val volume = volume(group)
        if (rounds.isEmpty() && laid.isEmpty()) return Swept(volume)
        val whole = carried.whole.mapTo(LinkedHashSet()) { it.name }
        val shift = ShiftMove(whole, by, tolerance, body.bounds.size.length, anew = carried.anew)
        val rims = rims(group)
        val ends = rounds.flatMap { it.edges }.toSet()
        val walls = rims.filter { it.edge in ends }.map { wall(it, group) }.toSet() + laid
        val sides = rims.withIndex().filter { (_, use) -> wall(use, group) in walls }
            .associate { (index, use) -> FaceName("$SIDE$index") to wall(use, group) }
        val sources = edges.entries.associate { (edge, went) -> went to edge }
        val rolled = RolledSweep(volume, shift, by, group.associateBy { called(FAR, it) }, sides, sources)
        val made = Resurfacing(volume, rolled, tolerance).result()
        if (laid.isEmpty()) return Swept(made, sides)
        // The edges found anew round a side lie as loose as the file drew those at the ends of the edge it rises from.
        val loose = rims.flatMapIndexed { index, use ->
            val drawn = listOf(use.edge.startVertex, use.edge.endVertex).maxOf(::looseAt)
            if (drawn > 0.0) made.faceNamed(FaceName("$SIDE$index"))?.edges.orEmpty().map { it to drawn } else emptyList()
        }
        return Swept(made, sides, loose.toMap())
    }

    /** How far off the edges that end at [vertex] lie together. */
    private fun looseAt(vertex: Vertex): Double = body.edgesEnding(vertex).sumOf { body.strayBy[it] ?: 0.0 }

    /** The edges round the faces carried, each as they run it. */
    private fun rims(whole: Set<Face>): List<Coedge> = whole.flatMap { carried -> carried.loops.flatMap { it.coedges } }
        .filter { use -> body.facesOn(use.edge).any { it !in whole } }

    private fun wall(use: Coedge, whole: Set<Face>): Face = body.facesOn(use.edge).first { it !in whole }

    /** Whether [carried] nowhere turns away from the way the face looks. */
    private fun facesTheMove(carried: Face): Boolean {
        val normals = carried.edges.map(carried::normalAtMiddleOf) + carried.interior.map(carried::normalAt)
        return normals.all { (it dot normal) >= -tolerance.angular }
    }

    private fun volume(whole: Set<Face>): Body {
        val near = whole.map { carried ->
            val loops = if (out) carried.loops.map(Loop::reversed) else carried.loops
            Face(carried.surface, carried.forward != out, loops, called(NEAR, carried))
        }
        val far = whole.map { carried ->
            val gone = carried.loops.map { loop -> Loop(loop.coedges.map { Coedge(gone(it.edge), it.forward) }) }
            val loops = if (out) gone else gone.map(Loop::reversed)
            Face(carried.surface.transformed(shift), carried.forward == out, loops, called(FAR, carried))
        }
        val sides = rims(whole).mapIndexed { index, use -> side(use, wall(use, whole), index) }
        return Body(near + far + sides)
    }

    /** The side that rises from [use], an edge round the faces carried as they run it, with [wall] across it. */
    private fun side(use: Coedge, wall: Face, index: Int): Face {
        val base = if (out) use else use.reversed()
        val top = Coedge(gone(base.edge), base.forward)
        val loops = if (base.edge.isClosed) {
            listOf(Loop(listOf(base)), Loop(listOf(top.reversed())))
        } else {
            listOf(Loop(listOf(base, Coedge(riser(base.endVertex), true), top.reversed(), Coedge(riser(base.startVertex), false))))
        }
        val far = by.normalized() * body.bounds.size.length
        val surface = wall.surface.takeIf { it.runsAlong(far, tolerance, base.edge.midpoint) } ?: swept(base.edge)
        val along = base.edge.curve.derivative((base.edge.start + base.edge.end) / 2.0) * (if (base.forward) 1.0 else -1.0)
        val forward = (surface.gradient(base.edge.midpoint) dot (along cross by)) > 0.0
        val label = FaceName("$SIDE$index")
        adjoining[label] = wall
        return Face(surface, forward, loops, label)
    }

    /** The surface [edge] sweeps along the move. */
    private fun swept(edge: Edge): Surface {
        val curve = edge.curve
        val round = curve is Circle && (curve.frame.z cross normal).length <= tolerance.angular
        return when {
            curve is Line -> Plane(Frame.fromZ(edge.midpoint, (curve.direction cross by).normalized()))
            curve is Circle && round -> Cylinder(curve.frame, curve.radius)
            curve is Circle && abs(curve.frame.z dot normal) <= tolerance.angular -> Plane(Frame.fromZ(edge.midpoint, curve.frame.z))
            else -> curve.asSpline(edge.start, edge.end, tolerance.linear).let { rail ->
                val net = rail.points.map { listOf(it, it + by) }
                BSplineSurface(rail.degree, 1, rail.knots, listOf(0.0, 0.0, 1.0, 1.0), net, rail.weights?.map { listOf(it, it) })
            }
        }
    }

    private fun gone(vertex: Vertex): Vertex = vertices.getOrPut(vertex) { Vertex(vertex.position + by) }

    private fun gone(edge: Edge): Edge = edges.getOrPut(edge) {
        Edge(edge.curve.transformed(shift), edge.start, edge.end, gone(edge.startVertex), gone(edge.endVertex))
    }

    private fun riser(vertex: Vertex): Edge = risers.getOrPut(vertex) {
        Edge(Line(vertex.position, by.normalized()), 0.0, by.length, vertex, gone(vertex))
    }

    private fun localSideGroup(made: Body, before: Body, side: (Face) -> Boolean): Set<Face> {
        val fresh = made.facesSince(before)
        val local = LinkedHashSet<Face>(fresh)
        val queue = ArrayDeque<Face>()
        fresh.filter(side).forEach(queue::addLast)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            for (neighbour in made.facesBeside(current)) {
                if ((side(neighbour) || neighbour.surface == current.surface) && local.add(neighbour)) queue.addLast(neighbour)
            }
        }
        return local
    }

    /**
     * [made] with each side joined to the wall it carries on, which a Boolean that cuts neither leaves apart, and each
     * face carried under its own name where it went.
     */
    private fun named(made: Body, before: Body): Body {
        val side = { piece: Face -> piece.name.value.startsWith(SIDE) }
        val local = localSideGroup(made, before, side)
        val joined = Simplifier(tolerance, across = { a, b -> side(a) || side(b) }, bySurface = true).run(local.toList())
        val (swept, kept) = joined.partition { piece -> (piece.origins + piece.name).any { it.value.startsWith(VOLUME) } }
        val taken = kept.mapTo(LinkedHashSet()) { it.name }
        val renamed = swept.associateWith { piece -> renamePiece(piece) { name -> claimName(name, made, local, taken) } }
        val finalLocal = joined.map { renamed[it] ?: it }
        val unchanged = finalLocal.filterTo(LinkedHashSet()) { it in local }
        val removed = local.filter { it !in unchanged }
        val added = finalLocal.filter { it !in unchanged }
        if (removed.isEmpty() && added.isEmpty()) return made
        val replaced = removed.associateWith { emptyList<Face>() }
        return if (made.motion == null) {
            carriedBody(made, replaced, added)
        } else {
            Body(made.faces.filter { it !in replaced } + added, made.motion)
        }
    }

    private fun claimName(name: FaceName, made: Body, local: Set<Face>, taken: MutableSet<FaceName>): FaceName =
        generateSequence(1) { it + 1 }
            .map { if (it == 1) name else FaceName("${name.value}#$it") }
            .first { cand -> cand !in taken && made.facesCalled(cand).all { it in local } && taken.add(cand) }

    private fun renamePiece(piece: Face, claim: (FaceName) -> FaceName): Face {
        val own = piece.origins.filterNot { it.value.startsWith(VOLUME) }.toSet()
        val went = piece.origins.firstOrNull { it.value.startsWith(FAR) }?.let { FaceName(it.value.removePrefix(FAR)) }
        val name = went ?: piece.name.takeIf(own::contains) ?: own.minOrNull() ?: FaceName("${face.name.value}~step")
        val called = claim(name)
        // The new step has its own face name, but the moved rim still answers to the original pair of faces.
        val sources = if (own.isEmpty() && went == null) {
            piece.origins.mapNotNull(adjoining::get).flatMap { it.origins }
        } else {
            emptyList()
        }
        return Face(piece.surface, piece.forward, piece.loops, called, own + sources + name + called)
    }

    private fun called(part: String, carried: Face) = FaceName("$part${carried.name.value}")
}

/**
 * A volume swept rigidly ([RiddenSweep]) with each of its [far] rounds that [shift] makes anew where that makes it, and
 * each of the [sides] beside one on the wall the round ran to there. [sources] are the body's edges the far ones went from.
 */
private class RolledSweep(
    volume: Body,
    private val shift: ShiftMove,
    private val by: Vec3,
    private val far: Map<FaceName, Face>,
    private val sides: Map<FaceName, Face>,
    private val sources: Map<Edge, Edge>,
) : SurfaceMove {
    /** Whether each side holds the volume on its wall's own side. */
    private val follows: Map<FaceName, Boolean> = volume.faces.filter { it.name in sides }.associate { side ->
        val edge = side.edges.first { it in sources }
        side.name to ((side.normalAtMiddleOf(edge) dot sides.getValue(side.name).surface.gradient(edge.midpoint)) > 0.0)
    }

    private fun source(face: Face): Face = far[face.name] ?: sides[face.name] ?: face

    private fun lay(face: Face): Boolean = face.name.value.startsWith(NEAR)

    override fun surfaceOf(face: Face): Surface =
        far[face.name]?.takeIf { shift.madeOf(it) != null }?.let(shift::surfaceOf) ?: sides[face.name]?.surface ?: face.surface

    override fun forwardOf(face: Face): Boolean = far[face.name]?.let { face.forward != (shift.forwardOf(it) != it.forward) }
        ?: follows[face.name] ?: face.forward

    override fun distanceOf(face: Face): Double = 0.0

    override fun cornerCarried(faces: List<Face>, p: Vec3): Vec3? = when {
        faces.any(::lay) -> p
        faces.any { far[it.name]?.let(shift::madeOf) != null } -> shift.cornerCarried(faces.map(::source).distinct(), p - by)
        else -> null
    }

    override fun curveCarried(edge: Edge, a: Face, b: Face): Curve? =
        sources[edge]?.let { shift.curveCarried(it, source(a), source(b)) } ?: edge.curve.takeIf { lay(a) || lay(b) }

    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve =
        sources[edge]?.let { shift.smooth(it, source(a), source(b), start, end) } ?: edge.curve
}
