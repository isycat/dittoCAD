package dittocad.kernel.topology

import dittocad.kernel.check.closedUp
import dittocad.kernel.construct.creasesSince
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.math.Vec3
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.ulp

/** How many roundings of its coordinates a point may lie off what it was solved on and still be held to lie on it. */
private const val ROUNDINGS = 64

/** What an edit made of a file's solid as written keeps near its faces: no nearer than the whole of the solid. */
internal const val AS_WRITTEN = Double.POSITIVE_INFINITY

/**
 * A solid as an edit works on it: [body], with the edges near the faces it changes laid on their faces, and the
 * [tolerance] to work on it at. [became] holds each edge that changed with what it is now.
 */
internal class NearEdit(val body: Body, val tolerance: Tolerance, private val became: Map<Edge, Pair<Edge, Boolean>>) {
    /** The edge that [was], one of the solid's before, is now. */
    fun edge(was: Edge): Edge = became[was]?.first ?: was
}

/**
 * This solid as an edit that changes its faces [touched] works on it. A file's edges stray from its faces; those of
 * [touched] and of the faces beside them that lie between two faces of closed form are laid on the curve the two meet
 * in, and a vertex of such edges is put where the surfaces round it meet. The edit is worked at the accuracy the edges
 * there then keep, not at that of the loosest edge anywhere in the solid ([Tolerance.beside]).
 *
 * An edge fitted as a B-spline is laid on whatever curve its faces meet in; a line or a conic only on another, and only
 * where it strays no further than [LOOSEST_FIT]: further off it is wrong, not loose. No edge moves further than twice
 * its stray. An edge is kept as written where no branch follows it, or its ends would then lie further from its
 * vertices; both faces of an edge take it together, so the solid stays as closed as it was, and a face none of whose
 * edges are laid is the same face still.
 *
 * Opening a file does none of this, and the solid itself never changes. What comes of it is kept with it, so a drag's
 * next step starts there. A solid that keeps to the model's resolution, as one dittoCAD made, is worked on as it is.
 */
internal fun Body.laidBeside(touched: Collection<Face>, tolerance: Tolerance): NearEdit {
    if (tolerance.beside != null || touched.isEmpty() || strayMost <= Tolerance.DEFAULT.linear) return NearEdit(this, tolerance, emptyMap())
    val changing = touched.toSet()
    return laidAmong.of(changing to tolerance) {
        val near = changing.flatMapTo(LinkedHashSet(changing), ::facesBeside)
        val edges = near.flatMapTo(LinkedHashSet()) { it.edges }
        val changed = laidAndSettled(edges, tolerance)
        // Made from this solid, so what was read of the faces that keep their edges is not read again.
        val remade = changed.keys.flatMapTo(LinkedHashSet(), ::facesOn).associateWith { listOf(it.withEdges(changed)) }
        val laid = if (remade.isEmpty()) this else carriedBody(this, remade, emptyList())
        val beside = edges.maxOf { laid.edgeGap(changed[it]?.first ?: it) }
        NearEdit(laid, tolerance.copy(beside = beside), changed)
    }
}

/**
 * What [edit] makes of this solid, whose faces [touched] it changes. It is made of the solid as it stands, and where that
 * is refused, or not made well ([isMadeWell]), of the solid as laid near those faces ([laidBeside]), where that is the
 * better made ([betterMade]). What a file fitted loosely all round agrees with itself, so an edit made well of it as
 * written stays that. Where laying them leaves the solid as it was, to be worked on at the same accuracy, a second try
 * would be the first again, and none is made, nor after a refusal laid edges would not lift ([liftable]). Where neither
 * is made, the refusal is of the solid as written.
 */
internal fun Body.editedOn(
    touched: Collection<Face>,
    tolerance: Tolerance,
    liftable: (Failure) -> Boolean = { true },
    edit: (NearEdit) -> Outcome<Body>,
): Outcome<Body> {
    val exact = strayMost <= Tolerance.DEFAULT.linear
    if (tolerance.beside != null || touched.isEmpty() || exact) return edit(NearEdit(this, tolerance, emptyMap()))
    val first = NearEdit(this, tolerance.copy(beside = AS_WRITTEN), emptyMap())
    val watched = BesideWatch()
    val asWritten = watchingBeside(watched) { edit(first) }
    val written = asWritten.orNull()
    val stays = when (asWritten) {
        is Outcome.Done -> isMadeWell(asWritten.value, touched)
        is Outcome.Failed -> !liftable(asWritten.failure)
    }
    val near = if (stays) first else laidBeside(touched, tolerance)
    return if (near.isWorkedOnAs(first, watched)) {
        asWritten
    } else {
        // An edit that changes nothing gives back the solid it was asked of, not the one laid; one left open is none.
        val made = edit(near).orNull()?.let { if (it === near.body) this else it }?.let { Outcome.Done(it).closedUp(this).orNull() }
        if (made != null && (written == null || betterMade(made, written))) Outcome.Done(made) else asWritten
    }
}

/** Whether an edit of this comes out as one of [other]: the same solid, with every accuracy [watched] saw unchanged. */
private fun NearEdit.isWorkedOnAs(other: NearEdit, watched: BesideWatch): Boolean =
    body === other.body && (sameFitAs(other) || watched.maxHeld <= maxOf(tolerance.linear, tolerance.beside ?: 0.0))

private fun NearEdit.sameFitAs(other: NearEdit): Boolean = tolerance.over(body).linear == other.tolerance.over(body).linear &&
    tolerance.meeting(body).linear == other.tolerance.meeting(body).linear

/**
 * Whether the edges [made] has new keep nearer their faces than the file's own round [touched] ([strayNear]), or than any
 * edge a file is held to ([LOOSEST_FIT]) and with no new crease: laid nearer still, they would make the same solid.
 */
private fun Body.isMadeWell(made: Body, touched: Collection<Face>): Boolean {
    val stray = strayOfMade(made)
    return stray * FIT_MARGIN <= strayNear(touched) || (stray <= LOOSEST_FIT && made.creasesSince(this).isEmpty())
}

/**
 * Whether [laid], made of this solid with its edges laid, is better made than [written], made of it as it stands: its
 * edges lie nearer their faces, and it leaves fewer creases, or as many and closes with no more faces.
 */
private fun Body.betterMade(laid: Body, written: Body): Boolean {
    if (strayOfMade(laid) >= strayOfMade(written)) return false
    val fewer = written.creasesSince(this).size - laid.creasesSince(this).size
    return fewer > 0 || (fewer == 0 && laid.faces.size <= written.faces.size)
}

/** How many faces and edges [EdgesNearEdit] inspected while settling laid edges: counted, never timed. */
internal object EdgesNearEditWork {
    @Volatile
    var edgesTouched = 0L
        internal set

    @Volatile
    var strayFacesChecked = 0L
        internal set
}

/** How far the edges that [made] of this solid has and this one does not lie off their faces at most, their vertices off them too. */
internal fun Body.strayOfMade(made: Body): Double = when {
    made === this -> 0.0
    made.faces !is RunFaces -> made.strayBy.maxOfOrNull { (edge, stray) -> if (holds(edge)) 0.0 else stray } ?: 0.0
    else -> {
        // Every edge absent before belongs only to faces made anew.
        val edges = LinkedHashSet<Edge>()
        for (face in made.facesSince(this)) {
            EdgesNearEditWork.strayFacesChecked++
            edges.addAll(face.edges)
        }
        edges.maxOfOrNull { edge -> if (holds(edge)) 0.0 else made.edgeGap(edge) } ?: 0.0
    }
}

private fun Body.edgeGap(edge: Edge): Double {
    val beside = facesOn(edge).maxOfOrNull { it.strays[edge] ?: 0.0 } ?: return 0.0
    return maxOf(edge.endGap, beside).takeIf { it > 0.0 } ?: 0.0
}

/** How far the edges of [touched] and of the faces beside them lie off their faces at most: no less than the model's resolution. */
private fun Body.strayNear(touched: Collection<Face>): Double {
    val near = touched.flatMapTo(LinkedHashSet(touched), ::facesBeside)
    return maxOf(Tolerance.DEFAULT.linear, near.maxOf { face -> face.edges.maxOfOrNull(::edgeGap) ?: 0.0 })
}

/**
 * This solid as the move, turn or shift of its face [face] that made [made] started from it: as it stands, or laid near
 * the face ([editedOn]). The faces such an edit leaves as they were have the edges of this one, so what is kept of the
 * solid before it, to be put back later, is kept of this.
 */
fun Body.startOfMoving(face: FaceName, made: Body, tolerance: Tolerance = Tolerance.DEFAULT): Body {
    val laid = laidAmong.kept(facesCalled(face).toSet() to tolerance)?.body ?: return this
    return if (laid.facesSince(this).any { it.edges.any { edge -> !holds(edge) && made.holds(edge) } }) laid else this
}

/** The faces called one of [names]. */
internal fun Body.facesCalledAll(names: Collection<FaceName>): List<Face> = names.flatMap(::facesCalled)

/** The faces beside any of [edges]. */
internal fun Body.facesOnAll(edges: Collection<Edge>): List<Face> = edges.flatMap(::facesOn)

/** Each of [edges], and each edge at a vertex of one, that changes as they are laid on their faces, with what it becomes. */
private fun Body.laidAndSettled(edges: Set<Edge>, tolerance: Tolerance): Map<Edge, Pair<Edge, Boolean>> {
    val strays = LinkedHashMap<Edge, Double?>()
    val strayAt = { edge: Edge -> strays.getOrPut(edge) { strayOf(edge) } }
    val loose = LinkedHashMap<Edge, Double>()
    for (edge in edges) {
        if (edgeGap(edge) <= Tolerance.DEFAULT.linear) continue
        val stray = strayAt(edge) ?: continue
        if (stray > tolerance.linear && (edge.curve is BSplineCurve || stray <= LOOSEST_FIT)) loose[edge] = stray
    }
    val candidates = laidOf(loose, tolerance)
    return if (candidates.isEmpty()) candidates else Settling(this, candidates, strayAt, tolerance).settled()
}

/**
 * Which of a [body]'s edges laid on their faces ([candidates], each with whether it runs against the written one) are
 * taken, and which vertices move to where their surfaces meet: settled together, since a vertex moves only where all
 * its edges lie on their faces, and an edge is taken only where its ends meet its vertices.
 */
private class Settling(
    private val body: Body,
    private val candidates: Map<Edge, Pair<Edge, Boolean>>,
    private val strays: (Edge) -> Double?,
    private val tolerance: Tolerance,
) {
    private val at: Map<Vertex, List<Edge>> = candidates.keys
        .flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
        .associateWith { vertex -> body.edgesAround(vertex).also { EdgesNearEditWork.edgesTouched += it.size } }
    private val meetings = LinkedHashMap<Vertex, Vec3?>()

    /** Where the surfaces round [vertex] meet, no further from it than its edges stray; null where they meet nowhere that near. */
    private fun meeting(vertex: Vertex): Vec3? = meetings.getOrPut(vertex) {
        val around = at.getValue(vertex)
        val surfaces = around.flatMap { body.facesOf.getValue(it).map(Face::surface) }.distinct()
        val reach = around.maxOf { maxOf(strays(it) ?: 0.0, it.endGap) } * 2 + tolerance.linear
        meetingOf(surfaces, vertex.position)?.takeIf { it.distanceTo(vertex.position) <= reach }
    }

    /**
     * Each edge that changes with what it becomes and whether that runs against it: found again with each laid edge
     * whose ends would open left as written, until none is. Every round leaves out an edge, so there are no more rounds
     * than edges laid.
     */
    fun settled(): Map<Edge, Pair<Edge, Boolean>> {
        var laid = candidates
        while (true) {
            val changed = changedBy(laid)
            val opened = laid.keys.filter { changed.getValue(it).first.endGap > maxOf(it.endGap, held(it.startVertex.position)) }
            if (opened.isEmpty()) return changed
            laid = laid - opened.toSet()
        }
    }

    private fun changedBy(laid: Map<Edge, Pair<Edge, Boolean>>): Map<Edge, Pair<Edge, Boolean>> {
        val moved = at.mapNotNull { (vertex, around) -> movedTo(vertex, around, laid)?.let { vertex to Vertex(it) } }.toMap()
        val affected = LinkedHashSet<Edge>(laid.keys)
        moved.keys.forEach { vertex -> affected += at.getValue(vertex) }
        EdgesNearEditWork.edgesTouched += affected.size
        return affected.associateWith { edge ->
            val (base, turned) = laid[edge] ?: (edge to false)
            between(base, moved[base.startVertex], moved[base.endVertex]) to turned
        }
    }

    /**
     * Where [vertex] moves to with the edges [laid]: where the surfaces round it meet, if one of the edges [around] it
     * is laid, every one of them lies on its faces, laid or as written, and none would end further from it there than
     * it does as written; null where it stays. An edge beside a spline's face, or left off its faces, keeps it.
     */
    private fun movedTo(vertex: Vertex, around: List<Edge>, laid: Map<Edge, Pair<Edge, Boolean>>): Vec3? {
        if (around.none(laid::containsKey)) return null
        if (around.any { it !in laid && (strays(it) ?: return null) > tolerance.linear }) return null
        val to = meeting(vertex) ?: return null
        val opens = around.any { edge ->
            val base = laid[edge]?.first ?: edge
            listOfNotNull(base.start.takeIf { base.startVertex === vertex }, base.end.takeIf { base.endVertex === vertex })
                .any { t -> base.curve.point(parameterNear(base.curve, to, t)).distanceTo(to) > maxOf(edge.endGap, held(to)) }
        }
        return to.takeUnless { opens }
    }

    /** [base] between the vertices its own moved to, [from] and [to], each null where it stays: its curve from the one to the other. */
    private fun between(base: Edge, from: Vertex?, to: Vertex?): Edge {
        if (from == null && to == null) return base
        val start = from?.let { parameterNear(base.curve, it.position, base.start) } ?: base.start
        val end = when {
            base.isClosed -> start + (base.end - base.start)
            else -> to?.let { parameterNear(base.curve, it.position, base.end) } ?: base.end
        }
        return Edge(base.curve, start, end, from ?: base.startVertex, to ?: base.endVertex)
    }
}

/** How near a point by [p] is held to what it was solved on: within [ROUNDINGS] roundings of its coordinates. */
private fun held(p: Vec3): Double = ROUNDINGS * maxOf(1.0, abs(p.x), abs(p.y), abs(p.z)).ulp

/**
 * The parameter of [curve] at the point of it nearest [p] beside [beside], where it passes it: found from there along
 * its tangent for as long as each step is at most half the last, and kept within the ends of a branch that has them.
 * A branch that leaves and comes back to one point has two parameters there, and the one beside the edge's is its own.
 */
private fun parameterNear(curve: Curve, p: Vec3, beside: Double): Double {
    val ends = endsOf(curve)
    var at = beside
    var last = Double.POSITIVE_INFINITY
    while (true) {
        val along = curve.derivative(at)
        val step = ((p - curve.point(at)) dot along) / (along dot along)
        if (step == 0.0 || !(abs(step) <= last / 2)) return at
        at = (at + step).let { if (ends.isEmpty()) it else it.coerceIn(ends.first(), ends.last()) }
        last = abs(step)
    }
}

/**
 * The point nearest [from] where [surfaces] all meet, by Newton's method on their signed distances for as long as each
 * step at least halves how far off the furthest lies, so in no more steps than that halving takes to reach a double's
 * rounding; null where it settles off one. A surface whose slope there no other's differs from by more than a double
 * tells apart, as a round's from the wall it runs into, adds nothing to a step and is only held to.
 */
private fun meetingOf(surfaces: List<Surface>, from: Vec3): Vec3? {
    val off = { p: Vec3 -> surfaces.maxOf { abs(it.signedDistance(p)) } }
    var at = from
    var best = off(at)
    while (best > 0.0) {
        val basis = ArrayList<Vec3>()
        var step = Vec3(0.0, 0.0, 0.0)
        for (surface in surfaces) {
            val slope = surface.gradient(at)
            val own = basis.fold(slope) { left, q -> left - q * (left dot q) }
            if (own.length <= sqrt(1.0.ulp)) continue
            val q = own / own.length
            step += q * ((surface.signedDistance(at) - (slope dot step)) / own.length)
            basis.add(q)
        }
        val next = at - step
        val nextOff = off(next)
        if (!(nextOff <= best / 2)) break
        at = next
        best = nextOff
    }
    return at.takeIf { best <= held(at) }
}
