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
    val movedVertices = vertices.associateWith { Vertex(transform.point(it.position)) }
    val movedEdges = edges.associateWith { edge ->
        val (start, end) = movedVertices.getValue(edge.startVertex) to movedVertices.getValue(edge.endVertex)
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
                if (transform.isRigid) moved.movedFrom(face, transform, movedEdges)
            }
        },
        if (transform.isRigid) Motion(motion?.source ?: this, transform after (motion?.transform ?: Transform.IDENTITY)) else null,
        // Unreflected, the same edges and vertices in the same order, moved: never found again from the moved faces.
        Body.Known(edges.map(movedEdges::getValue), vertices.map(movedVertices::getValue)).takeUnless { transform.reflects },
        if (transform.isRigid) standing ?: this else null,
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
    val surfaces = HashMap<Surface, Surface>()
    val copyOf = { surface: Surface -> surfaces.getOrPut(surface) { surface.unshared() } }
    val curves = HashMap<Curve, Curve>()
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
    }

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

    /** The surfaces and curves moved so far. */
    val moved: Long get() = shapes.load()

    internal fun count() {
        shapes.fetchAndAdd(1L)
    }
}

/**
 * What [AtRest] keeps of this body: its lookups, what is worked out of its faces and kept with its edges, its moved
 * surfaces and curves, and what its surfaces and curves read of their shapes.
 */
internal fun Body.heldAtRest(into: MutableSet<Forgettable>) {
    into += lookupsHeld
    for (face in faces) {
        face.workHeld?.let {
            into += it
            it.laidHeld?.let(into::add)
        }
        (face.surfaceHeld as? Forgettable)?.let(into::add)
        if (face.surfaceKnown) (face.surface as? BSplineSurface)?.let { into += it.shapeRead }
    }
    for (edge in edges) {
        edge.readsHeld?.let(into::add)
        (edge.curveHeld as? Forgettable)?.let(into::add)
        if (edge.curveHeld.isInitialized()) (edge.curve as? BSplineCurve)?.readKept?.let(into::add)
    }
}

/**
 * Lets go of what was read of this body's shapes, what was moved of its surfaces and curves, and what was worked out of
 * its faces and kept with its edges: worked out again, the same, when next asked for. A collision search lets go of a part's once no pair left reads it.
 */
fun Body.letGoOfReads() {
    val held = HashSet<Forgettable>()
    heldAtRest(held)
    held.forEach(Forgettable::forget)
}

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

/** Whether this moves without stretching or reflecting: its rows at right angles, each of length one, turning the right way. */
private val Transform.isRigid: Boolean
    get() = !reflects && listOf(row0, row1, row2).all { abs(it.length - 1.0) < RIGID } &&
        abs(row0 dot row1) < RIGID && abs(row1 dot row2) < RIGID && abs(row0 dot row2) < RIGID

// How near to right angles and unit length a rigid motion's rows are, far below anything a mesh shows.
private const val RIGID = 1e-12

/**
 * A value made when first asked, by whichever thread asks first (two at once make it alike, and either is kept), and
 * listed to be let go at rest ([AtRest]): made again, the same, when next asked.
 */
internal class TillRest<T : Any>(private val make: () -> T) :
    Lazy<T>,
    Forgettable {
    @Volatile
    private var known: T? = null

    override val value: T get() = known ?: make().also {
        known = it
        AtRest.list(this)
    }

    override fun isInitialized(): Boolean = known != null

    override fun forget() {
        known = null
    }
}
