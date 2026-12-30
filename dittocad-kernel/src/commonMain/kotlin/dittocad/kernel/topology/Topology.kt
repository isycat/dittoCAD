package dittocad.kernel.topology

import dittocad.kernel.KeptAmong
import dittocad.kernel.boolean.RUN_ON_REACHES
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.DiskMeasure
import dittocad.kernel.check.Finding
import dittocad.kernel.check.Integrals
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.Piercings
import dittocad.kernel.check.measureOf
import dittocad.kernel.construct.BallAnew
import dittocad.kernel.construct.Bores
import dittocad.kernel.construct.CarriedFace
import dittocad.kernel.construct.ChamfersRead
import dittocad.kernel.construct.FaceWalk
import dittocad.kernel.construct.Round
import dittocad.kernel.construct.RoundReading
import dittocad.kernel.construct.RoundTries
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.RoundsRead
import dittocad.kernel.construct.Swept
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.AtRest
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.CurveContact
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Forgettable
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.isSearched
import dittocad.kernel.geometry.splineBase
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.KeptLaid
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.reflect.KClass

/**
 * The identity of a face across evaluations. A base name says what made the face; a piece of a split face adds what
 * bounds it, so an unrelated edit neither renames the face nor gives its name to another face.
 */
data class FaceName(val value: String) : Comparable<FaceName> {
    override fun compareTo(other: FaceName): Int = value.compareTo(other.value)

    override fun toString(): String = value
}

/** Where a point lies relative to a face or a solid. */
enum class Containment { INSIDE, BOUNDARY, OUTSIDE }

/**
 * A value derived from immutable topology, computed on first use. Two threads may both compute it; either result is
 * the same, so no lock is taken.
 */
internal fun <T> cached(compute: () -> T): Lazy<T> = lazy(LazyThreadSafetyMode.PUBLICATION, compute)

/** A value found, which may be none: kept in a field, where null says it is not found yet. */
internal class Found<T>(val value: T)

/** How often something kept with an edge was given again where it would have been worked out anew: work saved, counted. */
internal object Kept {
    @Volatile
    var given = 0L
        private set

    fun count() {
        given++
    }
}

/** How many times an edge has been sought along for where it meets a surface ([Edge.contactWith]): counted work. */
internal object EdgeContacts {
    @Volatile
    var sought = 0L
        private set

    fun count() {
        sought++
    }
}

/** A corner of the model. Vertices are compared by identity: two at one position are two until unified. */
class Vertex(val position: Vec3) {
    override fun toString(): String = "Vertex(${position.x}, ${position.y}, ${position.z})"
}

/**
 * How a face sums along an edge: on [surface], the face [outward] or not, the edge run [forward] or back, its area
 * [alone] or with its volume and moments, in full or [rough]ly, as a check that asks only whether a face bounds any
 * area sums it.
 */
internal class Summing(
    val surface: Surface,
    val outward: Boolean,
    val forward: Boolean,
    val alone: Boolean,
    val rough: Boolean = false,
    val acrossU: Boolean = false,
    val adaptiveBounds: Aabb? = null,
) {
    /** Whether [other] sums the same: on this very surface, the same ways. */
    fun sameAs(other: Summing): Boolean = surface === other.surface && outward == other.outward && forward == other.forward &&
        alone == other.alone && rough == other.rough && acrossU == other.acrossU && adaptiveBounds == other.adaptiveBounds
}

/**
 * What a face summed along an edge, its `H` integrated from [base], and how far u runs along the edge, [sweep], where
 * the surface's own formula gives what a shift of base adds: `H` from another base differs by as much at every u.
 * Summed roughly, how far two rules [spread] on it.
 */
internal class EdgeSum(val base: Double, val sum: Integrals, val sweep: Double?, val spread: Integrals = Integrals.ZERO)

/** Where an edge met [surface] at [tolerance], as [Edge.contactWith] keeps it. */
internal class Contact(val surface: Surface, val tolerance: Tolerance, val found: CurveContact)

/**
 * Where the edge meets [surface] at [tolerance] ([curveSurfaceContact]), kept for the last few surfaces asked: a move
 * seeks an edge through a moved face's surface, and the check of what it made seeks the same edge through the same
 * surface again. Two threads may both seek it; either is the same.
 */
internal fun Edge.contactWith(surface: Surface, tolerance: Tolerance): CurveContact {
    contacts.firstOrNull { it.surface === surface && it.tolerance == tolerance }?.let { kept ->
        Kept.count()
        return kept.found
    }
    EdgeContacts.count()
    val found = curveSurfaceContact(curve, start, end, surface, tolerance)
    contacts = (contacts + Contact(surface, tolerance, found)).takeLast(Edge.KEPT)
    return found
}

/**
 * How a loop lies in its surface's parameters, drawn the way its face looks: its [windings] round a periodic u, the
 * [area] it encloses there, and the corners of its box, [low] and [high].
 */
internal class LoopOutline(val windings: Int, val area: Double, val low: Vec2, val high: Vec2)

/** How the loop of [uses] lay on [surface] for a face that faces [forward], as [Edge.outlineWithin] keeps it. */
internal class KeptOutline(val surface: Surface, val forward: Boolean, val uses: List<Coedge>, val outline: LoopOutline)

/**
 * How the loop of [uses], this edge its first, lies in [surface]'s parameters for a face that faces [forward], as
 * [draw] finds it: found once for that loop on that very surface and kept with this edge, for every face a cut makes
 * that holds the loop still. Two threads may both find it; either is the same.
 */
internal fun Edge.outlineWithin(surface: Surface, forward: Boolean, uses: List<Coedge>, draw: () -> LoopOutline): LoopOutline {
    outlines.firstOrNull { it.surface === surface && it.forward == forward && it.uses == uses }?.let { kept ->
        Kept.count()
        return kept.outline
    }
    return draw().also { outlines = (outlines + KeptOutline(surface, forward, uses, it)).takeLast(Edge.KEPT) }
}

/**
 * A bounded piece of [curve] from parameter [start] to [end], with [start] below [end]. A closed edge has one vertex,
 * so its two ends are the same object.
 */
class Edge internal constructor(
    private val made: Lazy<Curve>,
    val start: Double,
    val end: Double,
    val startVertex: Vertex,
    val endVertex: Vertex,
) {
    constructor(curve: Curve, start: Double, end: Double, startVertex: Vertex, endVertex: Vertex) :
        this(lazyOf(curve), start, end, startVertex, endVertex)

    /**
     * Its curve: given, or for an edge of a moved body ([transformed]) worked out the first time it is read. A large
     * assembly's part opened places every other part's volumes where they stand from it, and only what is then asked of
     * an edge moves its curve.
     */
    val curve: Curve get() = made.value

    /** Whether its curve is worked out: given, or read since its body was moved. */
    internal val curveKnown: Boolean get() = made.isInitialized()

    /** What holds its curve: given, or moved as it is first read ([Moving]). */
    internal val curveHeld: Lazy<Curve> get() = made

    val isClosed: Boolean get() = startVertex === endVertex

    /** The point halfway along its parameters, worked out once: read again and again as faces are compared. */
    val midpoint: Vec3 get() = midpointKept ?: curve.point((start + end) / 2).also { midpointKept = it }

    @Volatile
    private var midpointKept: Vec3? = null

    // What is worked out of the edge the first time it is asked, kept in fields of its own rather than in a lazy value
    // each ([cached]): a lazy value and the function it holds cost more than the value kept, and the RC buggy's edges and
    // faces held 1.2 million of them (2026-11-27). Two threads may both work one out; either result is the same.
    @Volatile
    private var boundsKept: Aabb? = null

    @Volatile
    private var endGapKept: Double? = null

    /** Its [box], once worked out. */
    @Volatile
    internal var boxKept: Aabb? = null

    /** Tight bounds, from the edge's ends and the curve's axis extremes within its span. */
    val bounds: Aabb get() = boundsKept ?: run {
        val extremes = curve.outermost(listOf(Vec3.X, Vec3.Y, Vec3.Z), start, end)
        Aabb.of(listOf(startVertex.position, endVertex.position) + extremes.map(curve::point))
    }.also { boundsKept = it }

    /** How far the edge's vertices lie from its curve's own ends. */
    internal val endGap: Double get() = endGapKept ?: maxOf(
        startVertex.position.distanceTo(curve.point(start)),
        endVertex.position.distanceTo(curve.point(end)),
    ).also { endGapKept = it }

    /**
     * What lets go at rest of what is kept with this edge, its drawings, areas and sums ([AtRest]): made and listed the
     * first time one is kept, and held by the edge alone, so it goes with the edge.
     */
    @Volatile
    private var reads: EdgeReads? = null

    /** What [AtRest] keeps of this edge in a body in use: what lets go of what is kept with it, where anything is. */
    internal val readsHeld: Forgettable? get() = reads

    private fun listed() {
        if (reads == null) reads = EdgeReads(this).also(AtRest::list)
    }

    /** Lets go of the drawings, areas and sums kept with this edge: worked out again, the same, when next asked for. */
    private fun forgetReads() {
        reads = null
        drawings = emptyList()
        areas = emptyList()
        sums = emptyList()
        roughSums = emptyList()
    }

    private class EdgeReads(private val edge: Edge) : Forgettable {
        override val inUse: Boolean get() = edge.uses > 0

        override fun forget() = edge.forgetReads()
    }

    /** How many bodies in use hold it ([AtRest.comeToRest]): counted at rest alone. */
    @Volatile
    internal var uses = 0

    /** What has been worked out of this edge on the surfaces of the faces it bounds, kept for the faces a cut makes of them. */
    @Volatile
    private var drawings: List<Drawing> = emptyList()

    @Volatile
    private var areas: List<LoopArea> = emptyList()

    private class Drawing(val surface: Surface, val forward: Boolean, val points: List<Vec2>)

    private class LoopArea(val surface: Surface, val forward: Boolean, val uses: Set<Coedge>, val area: Integrals)

    /** How the last few loops this edge was the first of lay on their surfaces ([outlineWithin]). */
    @Volatile
    internal var outlines: List<KeptOutline> = emptyList()

    @Volatile
    private var sums: List<Pair<Summing, EdgeSum>> = emptyList()

    // Rough sums kept apart, so as to push out none in full.
    @Volatile
    private var roughSums: List<Pair<Summing, EdgeSum>> = emptyList()

    /**
     * What a face summed along this edge as [summing] says, if one has: kept for the faces a move changes but leaves
     * this edge to, as the cone beside a face that moves, of a hundred edges, one of which moved.
     */
    internal fun summed(summing: Summing): EdgeSum? =
        (if (summing.rough) roughSums else sums).firstOrNull { it.first.sameAs(summing) }?.second

    /** Keeps [sum] as what a face sums along this edge as [summing] says. Two threads may both keep one; either is the same. */
    internal fun keep(summing: Summing, sum: EdgeSum) {
        val kept = { all: List<Pair<Summing, EdgeSum>> -> (all.filterNot { it.first.sameAs(summing) } + (summing to sum)).takeLast(KEPT) }
        if (summing.rough) roughSums = kept(roughSums) else sums = kept(sums)
        listed()
    }

    /** Where the edge met the last few surfaces it was sought through ([contactWith]). */
    @Volatile
    internal var contacts: List<Contact> = emptyList()

    /**
     * This edge as [draw] draws it in [surface]'s parameters, run [forward] or back: drawn once for that surface and
     * way, and given again to every face on that very surface the edge comes to bound, as the pieces a cut makes of a
     * face. Two threads may both draw it; either is the same.
     */
    internal fun drawnOn(surface: Surface, forward: Boolean, draw: () -> List<Vec2>): List<Vec2> {
        drawings.firstOrNull { it.surface === surface && it.forward == forward }?.let {
            Kept.count()
            return it.points
        }
        return draw().also {
            drawings = (drawings + Drawing(surface, forward, it)).takeLast(KEPT)
            listed()
        }
    }

    /**
     * What the loop of [uses], this edge among them, adds to the area of a face on [surface] that faces [forward], as
     * [integrate] finds it: found once for that loop on that very surface, kept with each of its edges, and given
     * again to every face that holds the same loop, as a face cut only in its outline holds its holes. With nothing to
     * [integrate] it by, what was kept, or null.
     */
    internal fun areaWithin(surface: Surface, forward: Boolean, uses: List<Coedge>, integrate: (() -> Integrals)?): Integrals? {
        val loop = uses.toSet()
        areas.firstOrNull { it.surface === surface && it.forward == forward && it.uses == loop }?.let {
            Kept.count()
            return it.area
        }
        val found = LoopArea(surface, forward, loop, (integrate ?: return null)())
        uses.forEach { use ->
            use.edge.areas = (use.edge.areas + found).takeLast(KEPT)
            use.edge.listed()
        }
        return found.area
    }

    /**
     * The parameters strictly within this edge's span where its curve's height along [axis] has a local extreme: kept for
     * the last few axes asked, as each face pair a Boolean weighs asks them of the same edges again ([extremesKept]).
     */
    fun extremes(axis: Vec3): List<Double> = extremesKept.firstOrNull { it.first == axis }?.second
        ?: curve.extremes(axis, start, end).also { found -> extremesKept = (extremesKept + (axis to found)).takeLast(KEPT) }

    // A contact's extremes along an axis are searched for along its traced spine: the walls of a shell asked them of the
    // same few edges for every face pair across two slabs, 2 s a join of two six-faced slabs.
    @Volatile
    private var extremesKept: List<Pair<Vec3, List<Double>>> = emptyList()

    /** The parameters among [values], moved by whole periods, that lie strictly within this edge's span. */
    fun withinSpan(values: List<Double>): List<Double> {
        val period = curve.period ?: return values.filter { it > start && it < end }
        return values.map { wrapped(it, start, period) }.filter { it > start && it < end }.sorted()
    }

    /** The parameter of the point of this edge nearest [p]. */
    fun parameterOf(p: Vec3): Double {
        val raw = curve.parameter(p)
        val period = curve.period ?: return raw.coerceIn(start, end)
        val within = wrapped(raw, start, period)
        if (within <= end) return within
        val toEnd = within - end
        val toStart = start + period - within
        return if (toEnd < toStart) end else start
    }

    fun distanceTo(p: Vec3): Double = curve.point(parameterOf(p)).distanceTo(p)

    /** The parameter at which the edge passes through [p] between its ends, or null where it does not or only ends there. */
    internal fun passing(p: Vec3, tolerance: Double): Double? {
        val ends = listOf(startVertex, endVertex).any { it.position.distanceTo(p) <= tolerance }
        return parameterOf(p).takeIf { !ends && curve.point(it).distanceTo(p) <= tolerance }
    }

    /** Points along the edge at [count] equal parameter steps, ends included. */
    fun samples(count: Int): List<Vec3> = List(count + 1) { index ->
        when (index) {
            0 -> startVertex.position
            count -> endVertex.position
            else -> curve.point(start + (end - start) * index / count)
        }
    }

    override fun toString(): String = "Edge(${startVertex.position} -> ${endVertex.position}, $curve)"

    internal companion object {
        /** How many surfaces' worth is kept with an edge: it bounds two faces, and a cut may give it two more. */
        const val KEPT = 4
    }
}

/** One use of an edge by a loop, along the edge when [forward]. */
data class Coedge(val edge: Edge, val forward: Boolean) {
    val startVertex: Vertex get() = if (forward) edge.startVertex else edge.endVertex
    val endVertex: Vertex get() = if (forward) edge.endVertex else edge.startVertex

    /** The curve parameter this use starts from. */
    val startParameter: Double get() = if (forward) edge.start else edge.end

    /** The curve parameter this use ends at. */
    val endParameter: Double get() = if (forward) edge.end else edge.start

    fun reversed() = Coedge(edge, !forward)
}

/** A closed boundary of a face, with the face's interior to its left seen against the face's outward normal. */
data class Loop(val coedges: List<Coedge>) {
    fun reversed() = Loop(coedges.asReversed().map(Coedge::reversed))
}

/**
 * [this] face made again, bounded by [loops]: a face of its own, as a body made anew holds, which where they are the
 * loops it has takes what was worked out of its surface and loops ([FaceWork]). Each face of a body made anew from
 * another traced its rim on its B-spline again: a face move of a large imported part traced every face's rim about ten
 * times (2026-11-19).
 */
fun Face.withLoops(loops: List<Loop>): Face = Face(surface, forward, loops, name, origins).also {
    if (loops ==
        this.loops
    ) {
        it.shareWork(this)
    }
}

/**
 * What is worked out of [face]'s surface and loops alone, and of nothing else of it, kept by each face made again on
 * them ([withLoops]): its extent, what it adds to its solid's volume, area and moments, its rim on its surface, how far
 * its edges stray off it, and whether it is a fillet along a curved edge or the ball where fillets meet.
 */
internal class FaceWork(internal val face: Face, private val moved: Moved? = null) : Forgettable {
    /** How many faces of bodies in use made from [face] share it ([Face.workShared]): counted at rest alone. */
    @Volatile
    var sharers = 0

    override val inUse: Boolean get() = face.uses > 0 || sharers > 0

    /** What a face moved rigidly takes from the face it was moved from, moved: its rim, its edges' strays, its points inside. */
    class Moved(val rim: () -> ParameterRim, val strays: () -> Map<Edge, Double>, val interior: () -> List<Vec3>)

    // Each worked out the first time it is asked and kept in a field of its own, as an edge's are ([Edge.bounds]).
    @Volatile
    private var extentKept: Aabb? = null

    @Volatile
    private var rimKept: ParameterRim? = null

    @Volatile
    private var tilesKept: List<Face>? = null

    @Volatile
    private var roundKept: TubeSpan? = null

    @Volatile
    private var straysKept: Map<Edge, Double>? = null

    @Volatile
    private var interiorKept: List<Vec3>? = null

    @Volatile
    private var sweptKept: Found<Swept?>? = null

    @Volatile
    private var ballKept: Found<Sphere?>? = null

    @Volatile
    private var holdingKept: Aabb? = null

    @Volatile
    private var measureKept: Integrals? = null

    val extent: Aabb get() = extentKept ?: extentOf(face).also { extentKept = it }

    val holding: Aabb get() = holdingKept ?: extentOf(face, face.box).also { holdingKept = it }

    val measure: Integrals get() = measureKept ?: measureOf(face).also { measureKept = it }

    /** Whether the face is measured already. */
    val measureKnown: Boolean get() = measureKept != null

    val rim: ParameterRim get() = rimKept ?: (moved?.rim?.invoke() ?: ParameterRim.of(face)).also {
        rimKept = it
        listed()
    }

    val tiles: List<Face> get() = tilesKept ?: tilesOf(face).also {
        tilesKept = it
        listed()
    }

    val tube: TubeSpan get() = roundKept ?: tubeSpan(face).also { roundKept = it }

    val strays: Map<Edge, Double> get() = straysKept ?: (moved?.strays?.invoke() ?: straysOf(face)).also {
        straysKept = it
        listed()
    }

    val interior: List<Vec3> get() = interiorKept ?: (moved?.interior?.invoke() ?: interiorOf(face)).also {
        interiorKept = it
        listed()
    }

    // The normals at the middles of edges asked ([Face.normalAtMiddleOf]), edge and normal in turn, by the edge itself.
    @Volatile
    private var middlesKept: Array<Any>? = null

    /**
     * The face's outward normal at the middle of [edge]: a search on its surface the first time, kept after. Reading a
     * file's fillets and chamfers asks it of each face again and again across the same edges.
     */
    fun normalAtMiddleOf(edge: Edge): Vec3 {
        val kept = middlesKept
        if (kept != null) {
            for (at in kept.indices step 2) if (kept[at] === edge) return kept[at + 1] as Vec3
        }
        val normal = face.normalAt(edge.midpoint)
        // Written over whole: a thread that loses its race to another's only leaves a normal to be found again.
        val size = kept?.size ?: 0
        middlesKept = Array(size + 2) { at ->
            when {
                at < size -> checkNotNull(kept)[at]
                at == size -> edge
                else -> normal
            }
        }
        listed()
        return normal
    }

    /** How the face's latest mesh lies in its chart, kept by [AtRest] while the face's body is in use ([Face.keepsLaid]). */
    @Volatile
    var laidHeld: Forgettable? = null

    /** Whether its rim is kept now: what a test of letting go at rest asks. */
    internal val rimKnown: Boolean get() = rimKept != null

    // Whether what is kept is listed to be let go at rest ([AtRest]): once, from the first kept till it is let go.
    @Volatile
    private var listedAtRest = false

    private fun listed() {
        if (listedAtRest) return
        listedAtRest = true
        AtRest.list(this)
    }

    /**
     * Lets go of the face's rim, its tiles, its edges' strays and its points inside, the largest of what is kept, worked
     * out again, the same, when next asked for: let go at rest unless its body is in use ([AtRest]). Its extent and what
     * it was read as stay: they are small, and what it was read as is what the fillets it holds were found by.
     */
    override fun forget() {
        listedAtRest = false
        rimKept = null
        tilesKept = null
        straysKept = null
        interiorKept = null
        middlesKept = null
    }

    val swept: Swept? get() = (
        sweptKept ?: Found(
            run {
                RoundWork.sweeps++
                Swept.of(face)
            },
        ).also { sweptKept = it }
        ).value

    val ball: Sphere? get() = (
        ballKept ?: Found(
            run {
                RoundWork.balls++
                BallAnew.sphereOf(face)
            },
        ).also { ballKept = it }
        ).value

    val sweptAmong = KeptAmong<Swept?>()

    /** The face read as a fillet on the last body asked ([RoundReading.roundOf]), kept for any body beside it alike. */
    @Volatile
    var roundRead: RoundReading.Read? = null

    // One for each reach the walls beside it run on to: a range's trial moves keep what a drag's steps ask.
    val carriedAmong = KeptAmong<CarriedFace?>(RUN_ON_REACHES)
}

/**
 * A bounded region of [surface]. The outward normal is the surface's natural normal when [forward], else its opposite.
 * [origins] holds every name this face answers to, [name] among them: merged faces keep all of theirs. A face with no
 * loops is the whole of a surface that closes every way round, as a ball's sphere is ([isWhole]).
 */
class Face internal constructor(
    private val made: Lazy<Surface>,
    val forward: Boolean,
    val loops: List<Loop>,
    val name: FaceName,
    origins: Set<FaceName>,
) {
    constructor(surface: Surface, forward: Boolean, loops: List<Loop>, name: FaceName, origins: Set<FaceName> = emptySet()) :
        this(lazyOf(surface), forward, loops, name, origins)

    // A finding names the old face. Only successful checks carry across the rename.
    internal constructor(face: Face, name: FaceName) : this(face.made, face.forward, face.loops, name, emptySet()) {
        given = face.workHeld
        edgesKept = face.edgesKept
        edgeTreeKept = face.edgeTreeKept
        loopTreeKept = face.loopTreeKept
        boundsKept = face.boundsKept
        reachKept = face.reachKept
        aloneKept = face.aloneKept?.takeIf { it.crossing == null }?.let { BodyCheck.Alone(this, null, it.area) }
        loopsFound = face.loopsFound?.takeIf { it.second == null }
        uncrossed = face.uncrossed
    }

    /**
     * Its surface: given, or for a face of a moved body ([transformed]) worked out the first time it is read. A large
     * assembly's part opened places every other part's volumes where they stand from it: the RC buggy's moved every
     * surface and curve of 641 parts on the window's thread, where drawing and picking them reads none (2026-11-19).
     */
    val surface: Surface get() = made.value

    /** Whether its surface is worked out: given, or read since its body was moved. */
    internal val surfaceKnown: Boolean get() = made.isInitialized()

    /** What holds its surface: given, or moved as it is first read ([Moving]). */
    internal val surfaceHeld: Lazy<Surface> get() = made

    /**
     * Every name this face answers to: those it is given, and its own, whoever made it. Its own alone, as most faces
     * answer to, kept as a set of one: a hashed set each took about a hundred bytes, of the RC buggy's 54 thousand faces
     * at rest (2026-12-03).
     */
    val origins: Set<FaceName> = (if (name in origins) origins else origins + name).let { if (it.size == 1) setOf(it.first()) else it }

    // What is worked out of the face the first time it is asked, each kept in a field of its own, as an edge's are
    // ([Edge.bounds]).
    @Volatile
    private var edgesKept: List<Edge>? = null

    @Volatile
    internal var rimIndex: RimIndex? = null

    @Volatile
    internal var disks: DiskMeasure? = null

    @Volatile
    private var edgeTreeKept: BoxTree? = null

    @Volatile
    private var loopTreeKept: BoxTree? = null

    @Volatile
    private var boundsKept: Aabb? = null

    @Volatile
    private var workKept: FaceWork? = null

    @Volatile
    private var reachKept: Double? = null

    @Volatile
    private var aloneKept: BodyCheck.Alone? = null

    val edges: List<Edge> get() = edgesKept ?: rimIndex?.edges
        ?: loops.flatMap { loop -> loop.coedges.map(Coedge::edge) }.distinct().also { edgesKept = it }

    /**
     * How far from any point of its box anything it is measured by may lie: its points, and a round face's axis or
     * centre; its box's diagonal, and the radius of a cylinder or a sphere.
     */
    val spread: Double get() = (bounds.max - bounds.min).length + when (val round = surface) {
        is Cylinder -> round.radius
        is Sphere -> round.radius
        else -> 0.0
    }

    /** Its edges' boxes ([Edge.box]) in a tree, found once: the edges near a point or crossing a scan are gone down to, never all tested. */
    internal val edgeTree: BoxTree get() = edgeTreeKept ?: BoxTree(edges.map { it.box }).also { edgeTreeKept = it }

    /** Its loops' boxes, each its edges' ([Edge.box]), in a tree, found once: the loops near a change are gone down to, never all tested. */
    internal val loopTree: BoxTree
        get() = loopTreeKept
            ?: BoxTree(loops.map { loop -> loop.coedges.map { it.edge.box }.reduce(Aabb::union) }).also { loopTreeKept = it }

    /** Tight bounds: its edges' and, on a surface that swells beyond them, where it does ([boxFrom]); a whole face's, its tiles'. */
    val bounds: Aabb get() = boundsKept ?: (
        if (tiled) tiles.map(Face::bounds).reduce(Aabb::union) else boxFrom(edges.map(Edge::bounds).reduce(Aabb::union))
        ).also { boundsKept = it }

    /** Takes [box] for its [bounds]: those a face moved alike worked out, the same to the last bit ([transformedAlike]). */
    internal fun boundedAs(box: Aabb) {
        boundsKept = box
    }

    /** What is worked out of the face's surface and loops: its own, or that of the face it was made again from ([withLoops]). */
    @Volatile
    private var given: FaceWork? = null

    private val work: FaceWork get() = workKept ?: (given ?: FaceWork(this)).also { workKept = it }

    /** What is worked out of the face's surface and loops, where any of it is: what [AtRest] keeps of a body in use. */
    internal val workHeld: FaceWork? get() = workKept ?: given

    /** Takes [laid], how the face's latest mesh lies in its chart, as what [AtRest] keeps of it while its body is in use. */
    internal fun keepsLaid(laid: KeptLaid) {
        val work = work
        laid.heldBy = work
        work.laidHeld = laid
    }

    /** The work this face shares with the face it was made again from, where it does ([shareWork]). */
    internal val workShared: FaceWork? get() = given?.takeIf { it.face !== this }

    /** How many bodies in use hold it ([AtRest.comeToRest]): counted at rest alone. */
    @Volatile
    internal var uses = 0

    /** Takes what was worked out of [face], a face on the same surface, the same way round, with the same loops. */
    internal fun shareWork(face: Face) {
        given = face.work
    }

    /**
     * Takes what is worked out of [face] as [transform] moves it: this face is [face] moved by a motion that keeps
     * lengths and turns nothing inside out, on its surface moved, bounded by its edges moved ([edges]). Its surface's
     * parameters are [face]'s, so its rim is [face]'s drawn through the points moved, its edges stray off it as far, and
     * its points inside are [face]'s moved ([Body.transformed]). A file's solid placed in its part is read and placed,
     * and finding its blends asked the rim and points of each.
     */
    internal fun movedFrom(face: Face, transform: Transform, edges: Map<Edge, Edge>) {
        given = FaceWork(
            this,
            FaceWork.Moved(
                rim = {
                    val carried = if (face.surface.splineBase != null) face.rim.moved(surface, edges, transform) else null
                    carried ?: ParameterRim.of(this)
                },
                strays = { face.strays.mapKeys { (edge, _) -> edges.getValue(edge) } },
                interior = { face.interior.map(transform::point) },
            ),
        )
    }

    /** A box holding the face whole ([extentOf]), worked out once: a pipe's asks where its points lie along the spine. */
    internal val extent: Aabb get() = work.extent

    /** A box holding the face whole as [extent] does, from its edges' [Edge.box]es: no traced edge searched along. */
    internal val holding: Aabb get() = work.holding

    /** Its [box], once worked out. */
    @Volatile
    internal var boxKept: Aabb? = null

    /**
     * Whether the face is worked out of its tiles ([tilesOf]): it is whole ([isWhole]), or goes round its torus's tube
     * and so lies in no one span of the torus's parameters ([goesRoundTheTube]).
     */
    val tiled: Boolean get() = isWhole || (!isTile && work.tube === TubeSpan.Whole)

    internal val tubeCut: TubeSpan.Cut? get() = if (isTile) null else work.tube as? TubeSpan.Cut

    /**
     * Whether this face is a tile of another ([tilesOf]): it lies in one span of its surface's parameters by how it was
     * parted, and is never tiled again. A face whose edge strays off its torus may read as going round the tube however
     * it is parted, and its tiles were tiled again until the stack ran out.
     */
    @Volatile
    internal var isTile: Boolean = false

    /**
     * The pieces a face is worked out in ([tilesOf]); the face itself, where it is not [tiled]. A face sharing the work of
     * another under another name ([shareWork], a file's solid named into a part) has those pieces under its own name and
     * as its own: pieces named as the other face's, or the other face itself, made a cut through a ball of a renamed
     * solid meet itself (RC buggy front suspension, 2026-12-03).
     */
    val tiles: List<Face> get() {
        val shared = work
        if (shared.face === this) return shared.tiles
        return ownTiles ?: shared.tiles.map { tile ->
            if (tile === shared.face) {
                this
            } else {
                Face(tile.surfaceHeld, tile.forward, tile.loops, name, origins).also {
                    it.isTile = true
                    it.shareWork(tile)
                }
            }
        }.also { ownTiles = it }
    }

    // The pieces of a face sharing another's work, under this face's own name ([tiles]).
    @Volatile
    private var ownTiles: List<Face>? = null

    /** The boundary in the surface's parameters, by which a face on a surface no plane scans is located. */
    internal val rim: ParameterRim get() = work.rim

    /** Points of its interior ([interiorPoints]), found once whichever faces share its work. */
    internal val interior: List<Vec3> get() = work.interior

    /** How far each edge strays from the surface ([straysOf]). */
    internal val strays: Map<Edge, Double> get() = rimIndex?.strays ?: work.strays

    /**
     * The face as a fillet along a curved edge as read among the faces beside it, kept with those faces
     * ([dittocad.kernel.construct.Rounds]).
     */
    internal val sweptAmong: KeptAmong<Swept?> get() = work.sweptAmong

    internal var roundRead: RoundReading.Read?
        get() = work.roundRead
        set(read) {
            work.roundRead = read
        }

    /**
     * The face made ready to be carried along edges with faces moved beside it, kept with those edges and faces
     * ([dittocad.kernel.construct.SmoothNeighbours]).
     */
    internal val carriedAmong: KeptAmong<CarriedFace?> get() = work.carriedAmong

    /**
     * How far past its edges' box the face may reach: as far as a file's edge strays off the surface beyond the model
     * resolution, the face's own boundary on its surface lying that far from the edge.
     */
    internal val reach: Double get() = reachKept ?: rimIndex?.let { 0.0 }
        ?: (strays.values.filter { it > Tolerance.DEFAULT.linear }.maxOrNull() ?: 0.0).also { reachKept = it }

    /** What the face adds to its solid's volume, area and moments ([measureOf]), integrated once whichever faces share its work. */
    internal val measure: Integrals get() = work.measure

    /** Whether the face is measured already ([measure]): its area and moments are then had at once. */
    val measured: Boolean get() = workHeld?.measureKnown == true

    /** What a check finds of the face alone ([BodyCheck.alone]), found once whichever solids hold it. */
    internal val alone: BodyCheck.Alone get() = aloneKept ?: BodyCheck.alone(this).also { aloneKept = it }

    /** The face as a fillet along a curved edge ([Swept.of]), found once whichever solids hold it. */
    internal val swept: Swept? get() = work.swept

    /** The face as the ball where fillets meet ([BallAnew.sphereOf]), found once whichever solids hold it. */
    internal val ball: Sphere? get() = work.ball

    /** What a check last found of how the face's loops lie to each other, with the tolerance it asked at. */
    @Volatile
    private var loopsFound: Pair<Tolerance, Finding?>? = null

    /**
     * What [find] finds of how the face's loops lie to each other, at [tolerance]: found once for a face, whichever
     * solids hold it, and again only when asked at another tolerance. Two threads may both find it; either is the same.
     */
    internal fun loopsApart(tolerance: Tolerance, find: () -> Finding?): Finding? {
        loopsFound?.takeIf { it.first == tolerance }?.let { return it.second }
        return find().also { loopsFound = tolerance to it }
    }

    /** Whether a check has found the face's loops lying apart at [tolerance] ([loopsApart]). */
    internal fun hasLoopsApart(tolerance: Tolerance): Boolean = loopsFound?.let { it.first == tolerance && it.second == null } == true

    /** The tolerance and the surfaces beside the face's edges with which a check last found none of its edges crossing. */
    @Volatile
    private var uncrossed: Pair<Tolerance, List<Surface?>>? = null

    /**
     * Whether a check has found that no two of the face's edges cross, at [tolerance], with [walls] the surfaces of the
     * faces beside its edges, edge by edge. Whether two of its edges cross turns on those edges, which are the face's
     * for good, and on the surface beside each: so a face a Boolean returns unchanged is not asked again while the
     * faces beside it lie on the surfaces they lay on, cut or not, whichever solids hold it. Surfaces are kept and no
     * faces: a face holds nothing of a solid it was asked in. Two threads may both ask and both say; either is the same.
     */
    internal fun isUncrossedWith(tolerance: Tolerance, walls: List<Surface?>): Boolean {
        val (at, with) = uncrossed ?: return false
        return at == tolerance && with.size == walls.size && with.indices.all { with[it] === walls[it] }
    }

    /** Keeps that no two of the face's edges cross, at [tolerance], with [walls] beside them ([isUncrossedWith]). */
    internal fun foundUncrossedWith(tolerance: Tolerance, walls: List<Surface?>) {
        uncrossed = tolerance to walls
    }

    /**
     * The outward unit normal at the middle of [edge], one of the face's or one it shares with a face beside it: where
     * the surface's parameters are a search, kept for the face after the first time ([FaceWork.normalAtMiddleOf]).
     */
    fun normalAtMiddleOf(edge: Edge): Vec3 = if (surface.isSearched) work.normalAtMiddleOf(edge) else normalAt(edge.midpoint)

    /** The outward unit normal at [p], a point on the face. */
    fun normalAt(p: Vec3): Vec3 {
        val natural = surface.normal(surface.parameters(p))
        return if (forward) natural else -natural
    }

    override fun toString(): String = "Face($name, $surface, forward=$forward, loops=${loops.size})"
}

/**
 * How a body was made from [source] by a rigid [transform] alone, its faces perhaps renamed: its faces, edges and
 * vertices are the source's, in the same order, moved. What is worked out from the source's shape, as its display
 * mesh, holds for it moved.
 */
class Motion(val source: Body, val transform: Transform)

/**
 * A solid: closed oriented faces, in one or more connected shells. An empty body is a valid result of a Boolean. One
 * made by moving another rigidly says so in its [motion].
 */
class Body internal constructor(val faces: List<Face>, val motion: Motion?, known: Known?, standing: Body? = null) {
    /**
     * This body as it stood before a rigid move made it, its faces named the same, where one did: what such a move keeps
     * (names, sizes, how faces meet, how far edges stray) is read of that body, whose faces and their work every
     * placement of it shares, and never moves this one's surfaces and curves.
     */
    val standing: Body? = standing

    // Its faces and edges looked up by name, by edge and by place, each made when first asked and let go at rest unless
    // the body is in use ([AtRest]): made again, the same, when next asked. The RC buggy's parts held 20 MB of them.
    private val lookups = ArrayList<TillRest<*>>()

    private fun <T : Any> tillRest(keptInUse: (T) -> Boolean = { true }, make: () -> T): TillRest<T> =
        TillRest(this, keptInUse, make).also { lookups += it }

    /** How many times it is held in use ([AtRest.comeToRest]): counted at rest alone. */
    @Volatile
    internal var uses = 0

    /** What [AtRest] keeps of this body's lookups while it is in use. */
    internal val lookupsHeld: List<Forgettable> get() = lookups

    // Each body can rebuild its ranks independently while sharing the runs of faces.
    constructor(faces: List<Face>, motion: Motion? = null) : this(if (faces is RunFaces) RunFaces(faces.tree) else faces, motion, null)

    /** Its edges and vertices in their order, where whatever made it knows them, as a move of a body does. */
    internal class Known(val edges: List<Edge>, val vertices: List<Vertex>)

    /**
     * The body this one was made from by a move that kept each of its faces but those [gone] as it was, the faces
     * beside each kept edge the same: what was read of that body among kept faces alone holds of this one. It holds
     * that body's [Answers] alone, not the body, so a chain of bodies each made from the one before keeps none of them.
     * A weak hold would keep them all on the web while one task runs: the browser keeps whatever is held weakly alive
     * till its task ends, and the kernel's wasm suite, one task, ran out of memory so.
     */
    internal class Descent(val from: Answers, val gone: Set<Face>, val added: Set<Face>? = null, val rims: RimChanges? = null) {
        constructor(from: Body, gone: Set<Face>, added: Set<Face>? = null, rims: RimChanges? = null) : this(from.answers, gone, added, rims)
    }

    // Let go at the first rest after the move ([AtRest]), the body in use or not: it pins the answers of the body it was
    // made from and the faces the move took away, and whatever reads it works its answer out without it.
    @Volatile
    private var descentKept: Descent? = null

    private val descentHeld = object : Forgettable {
        override val inUse: Boolean get() = false

        override fun forget() {
            descentKept = null
        }
    }

    internal var descent: Descent?
        get() = descentKept
        set(value) {
            descentKept = value
            if (value != null) AtRest.list(descentHeld)
        }

    /** What others worked out of this body, and which body it is to those who read it: [Answers]. */
    internal val answers = Answers()

    // A result for the whole body belongs to this body alone, never to its descendants.
    internal val latest = BodyResults()

    val edges: List<Edge> by cached { known?.edges ?: faces.flatMap(Face::edges).distinct() }

    // Only the last local Boolean check on this exact result can cover a later check on it.
    @Volatile
    internal var clearPiercings: Piercings.Searches? = null

    /** The tolerance and whether edges' crossings were asked, with what a check of the whole solid found at them. */
    @Volatile
    private var checked: Pair<Pair<Tolerance, Boolean>, List<Finding>>? = null

    /**
     * What [check] finds of the whole solid at [tolerance], edges' crossings asked or not: found once for a solid and
     * again only when asked otherwise. A move or a cut checks what it started from beside what it made, step after step
     * of a drag. Two threads may both find it; either is the same.
     */
    internal fun checked(tolerance: Tolerance, crossings: Boolean, check: () -> List<Finding>): List<Finding> {
        val asked = tolerance to crossings
        checked?.takeIf { it.first == asked }?.let { return it.second }
        return check().also { checked = asked to it }
    }

    /**
     * The tolerance at which the passes a Boolean makes over its result (edges more than two faces share parted, edges
     * of one curve joined, pinched vertices parted) were last found to leave this whole solid as it is: a Boolean that
     * keeps most of its faces then makes those passes over the faces it changed alone.
     */
    @Volatile
    internal var settledAt: Tolerance? = null

    /**
     * The body with the fillets beside some of its faces taken off ([Rounds.sharpAround]), kept with those faces and the
     * tolerance: each step of a drag of a face moves it from the body as it was.
     */
    internal val sharpAmong = KeptAmong<Outcome<Rounds.Sharp>>()

    /**
     * The body with the holes beside a face filled ([dittocad.kernel.construct.Bores.filled]), kept with the face and the
     * tolerance: each step of a drag of a face moves it from the body as it was.
     */
    internal val filledAmong = KeptAmong<Bores.Filled?>()

    /**
     * The body with the B-spline walls beside a face run on past their borders, kept with the face, the tolerance and
     * how far they run on ([dittocad.kernel.boolean.withWallsRunOnBeside]): each step of a drag of a face moves it from
     * the body as it was, and the faces run on are the same faces, with all that is worked out of them. One for each
     * reach, so a range's trial moves, which run them on to many, keep the one a drag's next step asks.
     */
    internal val runOnAmong = KeptAmong<Body>(RUN_ON_REACHES)

    /**
     * This solid as an edit of some of its faces works on it, the edges near them laid on their faces ([laidBeside]), kept
     * with those faces and the tolerance: each step of a drag starts from the solid as it was.
     */
    internal val laidAmong = KeptAmong<NearEdit>()

    /**
     * The bodies this makes with a face carried whole ([dittocad.kernel.construct.Shells.shiftFace]), kept with the face,
     * how far and the tolerance: the faces a part's solid read from a file holds in places of their own are carried one
     * after another from the solid as read, and each step of a drag of the last carries the ones before it again.
     */
    internal val shiftedAmong = KeptAmong<Outcome<Body>>()

    /**
     * What the walks of a face from this body find whatever their limit ([dittocad.kernel.construct.FaceWalk.Kept]), kept
     * with the face, the way it goes and the tolerance: each step of a drag walks the face from the body as it was, out
     * or in.
     */
    internal val walkAmong = KeptAmong<FaceWalk.Kept>()

    val vertices: List<Vertex> by cached {
        known?.vertices ?: edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()
    }

    val isEmpty: Boolean get() = faces.isEmpty()

    /**
     * How far the solid's edges stray from its faces, and its vertices from its edges, in millimetres. The kernel holds
     * its own to the model's resolution; a file's lie as near as the system that wrote it put them.
     */
    val fit: Double by cached {
        standing?.fit ?: (faces as? RunFaces)?.tree?.strayMost
            ?: maxOf(faces.maxOfOrNull { face -> face.strays.values.maxOrNull() ?: 0.0 } ?: 0.0, edges.maxOfOrNull { it.endGap } ?: 0.0)
    }

    /**
     * How far those of the solid's edges stray from its faces, and its vertices from its edges, that keep within
     * [LOOSEST_FIT]: the accuracy the solid holds to all over but at the edges beyond it, which are held each as loosely
     * as it lies ([looseness]).
     */
    val heldFit: Double by cached {
        standing?.heldFit ?: (faces as? RunFaces)?.tree?.heldStrayMost ?: run {
            val strays = faces.asSequence().flatMap { it.strays.values } + edges.asSequence().map { it.endGap }
            strays.filter { it <= LOOSEST_FIT }.maxOrNull() ?: 0.0
        }
    }

    /**
     * The edges that lie loose as a file's do, each with how far: further from a face than the model's resolution, or
     * their vertices off them. A point where one is crossed is known only as nearly, as a file's tolerant vertex is:
     * however far the writer left it, though a solid with an edge beyond [LOOSEST_FIT] is still
     * worked on at the model's resolution elsewhere.
     */
    internal val looseness: Map<Edge, Double> by cached {
        if (fit <= Tolerance.DEFAULT.linear) emptyMap() else strayBy.filterValues { it > Tolerance.DEFAULT.linear }
    }

    /**
     * The edges that lie off their faces or whose vertices lie off them at all, however little, each with how far, in the
     * solid's order of edges: found once for the solid, so each step of a move that carries them asks the few there are.
     */
    internal val strayBy: Map<Edge, Double> by cached { buildStrayBy(this) }

    /** Its fillets as read at a tolerance, along curved edges too or not, kept for each of the last few asked ([Rounds]). */
    internal val roundsRead = KeptAmong<RoundsRead>()

    @Volatile
    internal var roundClosings: Map<RoundTries.Kept, Outcome<Body>> = emptyMap()

    /** Its faces each read as a chamfer alone at a tolerance, where its chamfers were read whole ([Chamfers]). */
    internal val chamfersRead = KeptAmong<ChamfersRead>()

    /** The solid's volume, surface area and centroid, integrated once however often they are asked for. */
    val properties: MassProperties by cached { MassProperties.of(this) }

    val bounds: Aabb by cached { (faces as? RunFaces)?.tree?.bounds ?: unionBoxes(faces, Face::bounds) }

    /** A box holding every face whole as [extent] does, from the faces' [Face.holding] boxes: no traced edge searched along. */
    internal val box: Aabb by cached { unionBoxes(faces) { it.holding } }

    /** The faces' [Face.holding] boxes in a tree, for asking where a point lies ([locate]) without searching traced edges. */
    internal val holdTree: BoxTree by cached { BoxTree(faces.map { it.holding }) }

    /** A box holding every face whole ([extent]): [bounds], grown where a file's face reaches past its edges. */
    internal val extent: Aabb by cached { (faces as? RunFaces)?.tree?.extent ?: unionBoxes(faces) { it.extent } }

    /** How far its edges stray at most ([strayBy]), none where none does: a body made by changing a few faces reads its tree's. */
    internal val strayMost: Double get() = fit

    /** The boxes holding each whole face, in a tree, to find the faces near a point or a ray without testing them all. */
    internal val faceTree: BoxTree by cached { BoxTree(faces.map { it.extent }) }

    /** Whether every face is bounded, so each has a box ([faceTree]): a face nothing bounds is a fault of the kernel's own. */
    internal val bounded: Boolean by cached { (faces as? RunFaces)?.tree?.bounded ?: faces.none { it.loops.isEmpty() } }

    /** The faces that share an edge with [face], found through the edges each face lies on, gathered once for the solid. */
    fun facesBeside(face: Face): Set<Face> = face.edges.flatMapTo(LinkedHashSet()) { facesOf[it].orEmpty() }.apply { remove(face) }

    /** Each edge with the faces it lies on, gathered once for the solid: a move, its check and its shells each ask. */
    internal val facesOf: Map<Edge, List<Face>> get() = facesOfHeld.value

    internal val facesOfHeld: TillRest<Map<Edge, List<Face>>> = tillRest {
        LinkedHashMap<Edge, MutableList<Face>>().also { of ->
            faces.forEach { face ->
                face.edges.forEach {
                    of.getOrPut(it) { ArrayList(2) } +=
                        face
                }
            }
        }
    }

    /** Each edge with its uses, each by the face whose loop holds it, gathered once for the solid: a blend of it asks. */
    internal val usesOf: Map<Edge, List<Pair<Face, Coedge>>>
        get() = if (faces is RunFaces && !usesOfHeld.isInitialized()) EdgeUsesMap(facesOf) else usesOfHeld.value

    internal val usesOfHeld: TillRest<Map<Edge, List<Pair<Face, Coedge>>>> = tillRest {
        LinkedHashMap<Edge, MutableList<Pair<Face, Coedge>>>().also { of ->
            faces.forEach { face ->
                face.loops.forEach { loop -> loop.coedges.forEach { of.getOrPut(it.edge) { ArrayList(2) } += face to it } }
            }
        }
    }

    /** Each vertex with the faces round it, gathered once for the solid. */
    internal val facesAt: Map<Vertex, List<Face>> get() = facesAtHeld.value

    internal val facesAtHeld: TillRest<Map<Vertex, List<Face>>> = tillRest { buildFacesAt(faces) }

    /** Faces grouped by connection through shared edges. */
    val shells: List<List<Face>> by cached {
        val facesOfEdge = facesOf
        val seen = LinkedHashSet<Face>()
        faces.mapNotNull { seed ->
            if (seed in seen) null else reachable(seed) { face -> face.edges.flatMap(facesOfEdge::getValue) }.also(seen::addAll)
        }
    }

    /** Which shell each face lies in, how many there are and how each counts ([Shelled]): carried to a body made from this one. */
    internal val shelledHeld: TillRest<Shelled> = tillRest { Shelled.of(this) }

    /** The faces' [box]es in trees ([BoxLevels]): carried to a body made from this one, so a few faces changed are boxed alone. */
    // Trees carried from another body may hold things it no longer has: let go at rest, in use or not, and made whole
    // when next asked, so a body at rest holds no more than one made anew.
    internal val faceLevelsHeld: TillRest<BoxLevels<Face>> = tillRest(BoxLevels<*>::whole) { BoxLevels.of(faces) { it.box } }

    /** The faces' [Face.holding] boxes in carried trees ([BoxLevels]): initialized on demand and carried across edits. */
    internal val holdLevelsHeld: TillRest<BoxLevels<Face>> = tillRest(BoxLevels<*>::whole) { BoxLevels.of(faces) { it.holding } }

    /** The edges' [box]es in trees ([BoxLevels]), carried as [faceLevelsHeld] is. */
    internal val edgeLevelsHeld: TillRest<BoxLevels<Edge>> =
        tillRest(BoxLevels<*>::whole) { BoxLevels.of(facesOf.keys.toList()) { it.box } }

    /** The faces [edge] lies on, in the body's order: looked up, never searched for. */
    fun facesOn(edge: Edge): List<Face> = facesOf[edge].orEmpty()

    /** The edges that start or end at [vertex], in the body's order: looked up, never searched for. */
    fun edgesEnding(vertex: Vertex): List<Edge> = if (faces is RunFaces) {
        val incident = facesAt[vertex].orEmpty()
        val ordered = if (incident.size > 1) incident.sortedWith(inBodyOrder) else incident
        edgesAtVertex(ordered, vertex)
    } else {
        edgesAt[vertex].orEmpty()
    }

    /** The first face, in the body's order, that answers to [name] ([Face.origins]): looked up, never searched for. */
    fun faceNamed(name: FaceName): Face? = answering[name]?.first()

    /** The first face, in the body's order, whose own name is [name]: looked up, never searched for. */
    fun faceOfName(name: FaceName): Face? = called[name]?.first()

    /** The faces that answer to [name] ([Face.origins]), in the body's order. */
    fun facesAnswering(name: FaceName): List<Face> = answering[name].orEmpty()

    /** Where each face stands in the body's order, kept so a body made from this one by changing a few faces orders its own. */
    internal val ranksHeld: TillRest<Ranked> = tillRest { Ranked.of(faces) }

    /** Faces in the order they come in the body. */
    internal val inBodyOrder: Comparator<Face> get() = ranksHeld.value.let { ranked -> compareBy(ranked::rankOf) }

    /** Comparator ordering faces of this body in the order they appear in [faces]. */
    fun faceOrder(): Comparator<Face> = inBodyOrder

    /** Edges in the order they come in the body: by the first face using each, then along that face's loops. */
    internal val inEdgeOrder: Comparator<Edge>
        get() {
            val ranked = ranksHeld.value
            val first = { edge: Edge -> facesOf.getValue(edge)[0] }
            return compareBy<Edge> { ranked.rankOf(first(it)) }.thenBy { edge -> first(edge).edges.indexOf(edge) }
        }

    /** The faces whose own name is [name], in the body's order. */
    fun facesCalled(name: FaceName): List<Face> = called[name].orEmpty()

    /** The first face, in the body's order, whose own name is [name]. */
    fun faceCalled(name: FaceName): Face? = called[name]?.first()

    // The faces by their own names and by every name they answer to, each in the body's order: made once for a body,
    // so finding a face by name costs the same in a body of ten faces and of ten thousand.
    private val called: Map<FaceName, List<Face>> get() = calledHeld.value

    internal val supportsHeld: TillRest<Supports> = tillRest { Supports.of(faces, ranksHeld.value) }

    internal val calledHeld: TillRest<Map<FaceName, List<Face>>> = tillRest { faces.groupBy { it.name } }

    private val answering: Map<FaceName, List<Face>> get() = answeringHeld.value

    internal val answeringHeld: TillRest<Map<FaceName, List<Face>>> = tillRest {
        LinkedHashMap<FaceName, MutableList<Face>>().also { by ->
            faces.forEach { face -> face.origins.forEach { by.getOrPut(it) { ArrayList() } += face } }
        }
    }

    /** Each vertex with the edges at it, in the body's order of edges, gathered once for the solid. */
    internal val edgesAt: Map<Vertex, List<Edge>>
        get() = if (faces is RunFaces) VertexEdgesMap(facesAt, twice = false) else edgesAtCached

    private val edgesAtCached: Map<Vertex, List<Edge>> by cached { buildEdgesAt(edges) }

    /**
     * Each vertex with the edges at it, an edge that closes on itself listed once for each of its ends, in the body's
     * order of edges: gathered once for the solid, as each step of a drag moves a face of the same body.
     */
    internal val edgesAtEnds: Map<Vertex, List<Edge>> by cached { buildEdgesAtEnds(edges) }

    companion object {
        val EMPTY = Body(emptyList())
    }
}

private inline fun unionBoxes(faces: List<Face>, boxOf: (Face) -> Aabb): Aabb {
    val iterator = faces.iterator()
    if (!iterator.hasNext()) throw UnsupportedOperationException("Empty collection can't be reduced.")
    val first = boxOf(iterator.next())
    var minX = first.minX
    var minY = first.minY
    var minZ = first.minZ
    var maxX = first.maxX
    var maxY = first.maxY
    var maxZ = first.maxZ
    while (iterator.hasNext()) {
        val b = boxOf(iterator.next())
        if (b.minX < minX) minX = b.minX
        if (b.minY < minY) minY = b.minY
        if (b.minZ < minZ) minZ = b.minZ
        if (b.maxX > maxX) maxX = b.maxX
        if (b.maxY > maxY) maxY = b.maxY
        if (b.maxZ > maxZ) maxZ = b.maxZ
    }
    return Aabb(minX, minY, minZ, maxX, maxY, maxZ)
}

private fun buildStrayBy(body: Body): Map<Edge, Double> {
    if (body.fit <= 0.0) return emptyMap()
    val maxByEdge = LinkedHashMap<Edge, Double>()
    for (face in body.faces) {
        for ((edge, stray) in face.strays) {
            val prev = maxByEdge[edge]
            if (prev == null || stray > prev) maxByEdge[edge] = stray
        }
    }
    return LinkedHashMap<Edge, Double>().also { out ->
        for (edge in body.edges) {
            val most = maxOf(edge.endGap, maxByEdge[edge] ?: 0.0)
            if (most > 0.0) out[edge] = most
        }
    }
}

private fun buildFacesAt(faces: List<Face>): Map<Vertex, List<Face>> {
    val at = LinkedHashMap<Vertex, MutableList<Face>>()
    for (face in faces) {
        for (loop in face.loops) {
            for (use in loop.coedges) {
                addFaceAt(at, use.startVertex, face)
                addFaceAt(at, use.endVertex, face)
            }
        }
    }
    return at
}

private fun addFaceAt(at: MutableMap<Vertex, MutableList<Face>>, vertex: Vertex, face: Face) {
    val list = at.getOrPut(vertex) { ArrayList() }
    if (list.isEmpty() || list[list.lastIndex] !== face) list += face
}

private fun buildEdgesAtEnds(edges: List<Edge>): Map<Vertex, List<Edge>> = LinkedHashMap<Vertex, MutableList<Edge>>().also { at ->
    for (edge in edges) {
        at.getOrPut(edge.startVertex) { ArrayList() } += edge
        at.getOrPut(edge.endVertex) { ArrayList() } += edge
    }
}

/** [seed] and everything reachable from it through [neighbours], breadth first. */
internal fun <T> reachable(seed: T, neighbours: (T) -> List<T>): List<T> {
    // Each found once, in the order each ring of them is reached: the set of those seen is never copied, ring by ring.
    val seen = linkedSetOf(seed)
    val found = arrayListOf(seed)
    var next = 0
    while (next < found.size) neighbours(found[next++]).forEach { if (seen.add(it)) found += it }
    return found
}

/**
 * An answer kept with a body, and the faces it was read from: held as a plain array, as they are only ever looked
 * through once ([keptOrCarried]), never as a set of their own.
 */
internal class KeptAnswer(val value: Any, val read: Array<Face>)

/**
 * What others worked out of a body, by their own keys, each with the faces it was read from ([keptOrCarried]); one
 * body's own, so which body was read is told by it without holding the body.
 */
internal class Answers {
    // Every edge has two opposite uses, independent of any geometric tolerance.
    @Volatile
    var paired = false

    @Volatile
    var kept: Map<Any, KeptAnswer> = emptyMap()
}

@OptIn(ExperimentalAtomicApi::class)
internal class BodyResults {
    private class Result(val key: Any, val answer: Outcome<Body>?)

    private val byOperation = AtomicReference<Map<KClass<*>, Result>>(emptyMap())

    private fun resultFor(key: Any) = byOperation.load()[key::class]?.takeIf { it.key == key }

    private fun keep(key: Any, answer: Outcome<Body>?) {
        val entry = key::class to Result(key, answer)
        while (true) {
            val previous = byOperation.load()
            if (byOperation.compareAndSet(previous, previous + entry)) return
        }
    }

    fun read(key: Any, make: () -> Outcome<Body>): Outcome<Body> = resultFor(key)?.answer ?: make().also { keep(key, it) }

    fun readOrNull(key: Any, make: () -> Outcome<Body>?): Outcome<Body>? {
        resultFor(key)?.let { return it.answer }
        return make().also { keep(key, it) }
    }
}

/** One result per operation, identified by its key class. The key must include every input other than this body. */
fun Body.latestResult(key: Any, make: () -> Outcome<Body>): Outcome<Body> = latest.read(key, make)

/** The operation can return no result. Keep that answer too, leaving the choice of fallback to the caller. */
fun Body.latestResultOrNull(key: Any, make: () -> Outcome<Body>?): Outcome<Body>? = latest.readOrNull(key, make)

/**
 * The answer [make] gives for [key], kept with this body; on a body a move made from one that kept it, that one's,
 * where the move made none of the faces anew that it was read from ([Body.Descent]). [make] gives the answer and those
 * faces: every face whose loops, or whose neighbours across its edges, the answer turns on.
 */
fun <T : Any> Body.keptOrCarried(key: Any, make: () -> Pair<T, Set<Face>>): T {
    answers.kept[key]?.let {
        @Suppress("UNCHECKED_CAST")
        return it.value as T
    }
    val descent = descent
    val carried = descent?.from?.kept?.get(key)?.takeIf { kept -> kept.read.none { it in descent.gone } }
    val answer = carried ?: make().let { (value, read) -> KeptAnswer(value, read.toTypedArray()) }
    answers.kept = answers.kept + (key to answer)
    @Suppress("UNCHECKED_CAST")
    return answer.value as T
}
