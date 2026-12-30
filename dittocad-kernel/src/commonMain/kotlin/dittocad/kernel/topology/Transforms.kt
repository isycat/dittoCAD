package dittocad.kernel.topology

import dittocad.kernel.geometry.AtRest
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Forgettable
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.sharingShapeWith
import dittocad.kernel.geometry.unshared
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.abs

/**
 * The body moved by [transform], with the same topology and face names. Each surface keeps its normal on the side it
 * was, so a reflection, which turns the way round each face's boundary runs, runs every loop the other way. Moved
 * rigidly, it remembers what it was moved from ([Body.motion]). Its surfaces and curves are moved as each is first read.
 */
fun Body.transformed(transform: Transform): Body = transformed(transform, null)

/**
 * The body moved by [transform] as [transformed] moves it, each of its surfaces reading what it reads once of its shape
 * ([sharingShapeWith]) as the surface of the same face of [like] does: [like] is this body moved the same way, or this
 * body itself where [transform] moves nothing. The collision search's workers each search a body of a part on their own
 * copy, and each copy read the same bends again, a tenth of all the search's garbage on MiniSB. [boxes], where given, are
 * the [Face.bounds] of each face of another copy moved alike: this one's are the same to the last bit, its faces and
 * edges the same moved the same way, and are not worked out again; the search moves a part's bodies again for each pair.
 */
fun Body.transformedAlike(transform: Transform, like: Body, boxes: List<Aabb>? = null): Body {
    require(like.faces.size == faces.size) { "a body to share shapes with is this one moved alike" }
    require(boxes == null || boxes.size == faces.size) { "a box for each face" }
    return transformed(transform, like, boxes)
}

private fun Body.transformed(transform: Transform, like: Body?, boxes: List<Aabb>? = null): Body {
    MovedCopies.countBody()
    val rigid = transform.isRigid
    val movedVertices = vertices.associateWith { Vertex(transform.point(it.position)) }
    val movedEdges = edges.associateWith { edge ->
        val start = movedVertices.getValue(edge.startVertex)
        val end = movedVertices.getValue(edge.endVertex)
        Edge(moving { edge.curve.transformed(transform) }, edge.start, edge.end, start, end)
    }
    return Body(
        faces.mapIndexed { index, face ->
            val loops = face.loops.map { loop ->
                val coedges = loop.coedges.map { Coedge(movedEdges.getValue(it.edge), it.forward) }
                Loop(if (transform.reflects) coedges.reversed().map { Coedge(it.edge, !it.forward) } else coedges)
            }
            val surface = moving {
                face.surface.transformed(transform).also { moved -> like?.let { moved.sharingShapeWith(it.faces[index].surface) } }
            }
            Face(surface, face.forward, loops, face.name, face.origins).also { moved ->
                boxes?.let { moved.boundedAs(it[index]) }
                if (rigid) moved.movedFrom(face, transform, movedEdges)
            }
        },
        if (rigid) Motion(motion?.source ?: this, transform after (motion?.transform ?: Transform.IDENTITY)) else null,
        // Unreflected, the same edges and vertices in the same order, moved: never found again from the moved faces.
        Body.Known(edges.map(movedEdges::getValue), vertices.map(movedVertices::getValue)).takeUnless { transform.reflects },
        if (rigid) standing ?: this else null,
    )
}

/**
 * The same solid on copies of its surfaces and curves with nothing found on them yet ([unshared]): the same faces,
 * edges and vertices, in the same order, that hold nothing a search of this body or of what it was made from kept. A
 * result kept long after the work that made it, as a collision's overlap is, otherwise holds on to every nearest-point
 * search, bend table and box tree that work built on the surfaces it shares with its operands (the RC buggy's collision
 * search, 2026-11-24). An edge traced where two faces meet runs on those faces' copies, as it ran on the faces.
 */
fun Body.unsearched(): Body {
    val surfaces = LinkedHashMap<Surface, Surface>()
    val copyOf = { surface: Surface -> surfaces.getOrPut(surface) { surface.unshared() } }
    val curves = LinkedHashMap<Curve, Curve>()
    val edgesNow = edges.associateWith { edge ->
        val curve = curves.getOrPut(edge.curve) {
            when (val curve = edge.curve) {
                is IntersectionCurve -> curve.onto(copyOf(curve.first), copyOf(curve.second))
                else -> curve.unshared()
            }
        }
        Edge(curve, edge.start, edge.end, edge.startVertex, edge.endVertex)
    }
    return Body(
        faces.map { face ->
            val loops = face.loops.map { loop -> Loop(loop.coedges.map { Coedge(edgesNow.getValue(it.edge), it.forward) }) }
            Face(copyOf(face.surface), face.forward, loops, face.name, face.origins)
        },
        null,
        Body.Known(edges.map(edgesNow::getValue), vertices),
    )
}

/** A surface or curve moved as it is first read, by whichever thread reads it first. */
private fun <T : Any> moving(move: () -> T): Lazy<T> = Moving(move)

/**
 * A surface or curve moved as it is first read, by whichever thread reads it first (two at once move it alike, and
 * either is kept), and listed to be let go at rest ([AtRest]): moved again, the same, when next read. The RC buggy's
 * parts placed in their assembly held about 150 MB of moved surfaces and curves at rest, read by its collision search.
 */
internal class Moving<T : Any>(private val move: () -> T) :
    Lazy<T>,
    Forgettable {
    @Volatile
    private var known: T? = null

    override val value: T get() = known ?: move().also {
        known = it
        MovedCopies.count()
        AtRest.list(this)
        // What is read of its shape is kept as long as it is in use: a read shared with a surface moved before it is
        // that surface's ([sharingShapeWith]).
        when (it) {
            is BSplineSurface -> it.shapeRead.heldBy(this)
            is BSplineCurve -> it.heldBy = this
        }
    }

    /** How many bodies in use hold it, each as often as it holds it ([Body.used]): counted at rest alone. */
    @Volatile
    var uses = 0

    override val inUse: Boolean get() = uses > 0

    override fun isInitialized(): Boolean = known != null

    override fun forget() {
        known = null
    }
}

/**
 * How many surfaces and curves of moved bodies have been moved since the kernel was loaded, each a copy of its
 * source's ([transformed]): what a test counts copies by. A placed solid is read through what it was placed from.
 */
@OptIn(ExperimentalAtomicApi::class)
object MovedCopies {
    private val shapes = AtomicLong(0L)

    private val netsCopied = AtomicLong(0L)

    private val bodiesLaidOut = AtomicLong(0L)

    /** The surfaces and curves moved so far. */
    val moved: Long get() = shapes.load()

    /** The B-spline nets copied so far, each for a surface or curve moved, by whatever moved it. */
    val nets: Long get() = netsCopied.load()

    /** The bodies laid out moved so far: each a face, an edge and a vertex for each of the body's own, moved. */
    val bodies: Long get() = bodiesLaidOut.load()

    internal fun count() {
        shapes.fetchAndAdd(1L)
    }

    internal fun countNet() {
        netsCopied.fetchAndAdd(1L)
    }

    internal fun countBody() {
        bodiesLaidOut.fetchAndAdd(1L)
    }
}

/**
 * What [AtRest] keeps of this body: its lookups, what is worked out of its faces and kept with its edges, its moved
 * surfaces and curves, and what its surfaces and curves read of their shapes.
 */
internal fun Body.heldAtRest(into: MutableSet<Forgettable>) = forEachHeld { into += it }

/** Each of what [AtRest] keeps of this body ([heldAtRest]), gone through in place. */
internal inline fun Body.forEachHeld(each: (Forgettable) -> Unit) {
    val lookups = lookupsHeld
    for (at in lookups.indices) each(lookups[at])
    for (at in faces.indices) {
        val face = faces[at]
        face.workHeld?.let {
            each(it)
            it.laidHeld?.let(each)
        }
        (face.surfaceHeld as? Forgettable)?.let(each)
        if (face.surfaceKnown) (face.surface as? BSplineSurface)?.let { each(it.shapeRead) }
    }
    val edges = edges
    for (at in edges.indices) {
        val edge = edges[at]
        edge.readsHeld?.let(each)
        (edge.curveHeld as? Forgettable)?.let(each)
        if (edge.curveHeld.isInitialized()) (edge.curve as? BSplineCurve)?.readKept?.let(each)
    }
}

/**
 * Counts this body in use [by] more ([AtRest.comeToRest]): it, its faces and edges, the work a face shares with the face
 * it was made from, its moved surfaces and curves, and the shapes it holds as given, each shared with other bodies counted
 * for each. Called alike as it comes into use and goes out of it, it counts each the same both ways: a moved surface or
 * curve is counted where it is held, the one it moves to by that ([Moving.inUse]), so one moved since is never counted.
 */
internal fun Body.used(by: Int) {
    uses += by
    for (at in faces.indices) {
        val face = faces[at]
        face.uses += by
        face.workShared?.let { it.sharers += by }
        when (val held = face.surfaceHeld) {
            is Moving<*> -> held.uses += by
            else -> (held.value as? BSplineSurface)?.let { it.shapeRead.uses += by }
        }
    }
    val edges = edges
    for (at in edges.indices) {
        val edge = edges[at]
        edge.uses += by
        when (val held = edge.curveHeld) {
            is Moving<*> -> held.uses += by
            else -> (held.value as? BSplineCurve)?.let { it.uses += by }
        }
    }
}

/**
 * Lets go of what was read of this body's shapes, what was moved of its surfaces and curves, and what was worked out of
 * its faces and kept with its edges: worked out again, the same, when next asked for. A collision search lets go of a part's once no pair left reads it.
 */
fun Body.letGoOfReads() {
    val held = LinkedHashSet<Forgettable>()
    heldAtRest(held)
    held.forEach(Forgettable::forget)
}

/**
 * Whether anything let go at rest is held worked out of this body now: a face's rim, what is kept with an edge, or a
 * lookup of its faces. What a test of letting go asks.
 */
val Body.holdsReads: Boolean
    get() = faces.any { it.workHeld?.rimKnown == true } || edges.any { it.readsHeld != null } ||
        lookupsHeld.any { (it as? Lazy<*>)?.isInitialized() == true }

/**
 * The body with every face renamed by [rename], as when a feature takes ownership of a body another made: each face on
 * its surface as it is held, so a moved body's surfaces are still worked out only as they are read ([transformed]).
 */
fun Body.renamed(rename: (FaceName) -> FaceName): Body = Body(
    faces.map { face ->
        Face(face.surfaceHeld, face.forward, face.loops, rename(face.name), face.origins.map(rename).toSet()).also { it.shareWork(face) }
    },
    motion ?: Motion(this, Transform.IDENTITY),
)

/**
 * The body this one is with its faces renamed ([renamed]): the same faces in the same order on the same loops, moved
 * nowhere. What was worked out of that body's faces holds of this one's under their new names. Null where it is no
 * such body.
 */
internal val Body.renamedFrom: Body?
    get() {
        val source = motion?.takeIf { it.transform == Transform.IDENTITY }?.source ?: return null
        val (was, now) = source.faces to faces
        return source.takeIf { was.size == now.size && was.indices.all { was[it].loops === now[it].loops } }
    }

/** Whether this moves without stretching or reflecting: its rows at right angles, each of length one, turning the right way. */
internal val Transform.isRigid: Boolean get() = !reflects && hasUnitRows() && isOrthogonal()

private fun Transform.hasUnitRows(): Boolean = isUnitLength(row0) && isUnitLength(row1) && isUnitLength(row2)

private fun isUnitLength(row: Vec3): Boolean = abs(row.length - 1.0) < RIGID

private fun Transform.isOrthogonal(): Boolean = abs(row0 dot row1) < RIGID && abs(row1 dot row2) < RIGID && abs(row0 dot row2) < RIGID

// How near to right angles and unit length a rigid motion's rows are, far below anything a mesh shows.
private const val RIGID = 1e-12

/**
 * A value made when first asked, by whichever thread asks first (two at once make it alike, and either is kept), and
 * listed to be let go at rest ([AtRest]): made again, the same, when next asked.
 */
internal class TillRest<T : Any>(private val owner: Body, private val keptInUse: (T) -> Boolean = { true }, private val make: () -> T) :
    Lazy<T>,
    Forgettable {
    // A value [keptInUse] turns down is let go at rest though its body is in use, and made whole when next asked.
    override val inUse: Boolean get() = owner.uses > 0 && known?.let(keptInUse) != false

    @Volatile
    private var known: T? = null

    override val value: T get() = known ?: make().also {
        known = it
        AtRest.list(this)
    }

    override fun isInitialized(): Boolean = known != null

    /** Takes [value], made otherwise than from scratch: carried from the body this one was made from. */
    fun seed(value: T) {
        known = value
        AtRest.list(this)
    }

    override fun forget() {
        known = null
    }
}
