package dittocad.kernel.topology

import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.sharingShapeWith
import dittocad.kernel.geometry.unshared
import dittocad.kernel.math.Transform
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
 * copy, and each copy read the same bends again, a tenth of all the search's garbage on MiniSB.
 */
fun Body.transformedAlike(transform: Transform, like: Body): Body {
    require(like.faces.size == faces.size) { "a body to share shapes with is this one moved alike" }
    return transformed(transform, like)
}

private fun Body.transformed(transform: Transform, like: Body?): Body {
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
                if (transform.isRigid) moved.movedFrom(face, transform, movedEdges)
            }
        },
        if (transform.isRigid) Motion(motion?.source ?: this, transform after (motion?.transform ?: Transform.IDENTITY)) else null,
        // Unreflected, the same edges and vertices in the same order, moved: never found again from the moved faces.
        Body.Known(edges.map(movedEdges::getValue), vertices.map(movedVertices::getValue)).takeUnless { transform.reflects },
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
private fun <T> moving(move: () -> T): Lazy<T> = lazy(LazyThreadSafetyMode.PUBLICATION, move)

/** The body with every face renamed by [rename], as when a feature takes ownership of a body another made. */
fun Body.renamed(rename: (FaceName) -> FaceName): Body = Body(
    faces.map { face ->
        Face(face.surface, face.forward, face.loops, rename(face.name), face.origins.map(rename).toSet()).also { it.shareWork(face) }
    },
    motion ?: Motion(this, Transform.IDENTITY),
)

/** Whether this moves without stretching or reflecting: its rows at right angles, each of length one, turning the right way. */
private val Transform.isRigid: Boolean
    get() = !reflects && listOf(row0, row1, row2).all { abs(it.length - 1.0) < RIGID } &&
        abs(row0 dot row1) < RIGID && abs(row1 dot row2) < RIGID && abs(row0 dot row2) < RIGID

// How near to right angles and unit length a rigid motion's rows are, far below anything a mesh shows.
private const val RIGID = 1e-12
