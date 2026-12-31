@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionPick
import dittocad.model.document.Cutting
import dittocad.model.document.Document
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.Keep
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.Volume
import dittocad.model.evaluation.cornerAt
import dittocad.model.evaluation.laidOutView
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.point
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import kotlin.math.abs

/**
 * What Dissolve takes of what is selected now: faces picked alone, or edges alone, or vertices alone, each of a solid
 * of the part being edited. Empty where anything else is picked beside them, as an action that would leave part of the
 * pick out is not offered.
 */
internal sealed interface Dissolvable {
    val isEmpty: Boolean

    class Faces(val faces: List<FaceKey>) : Dissolvable {
        override val isEmpty: Boolean get() = faces.isEmpty()
    }

    class Corners(val corners: List<CornersGone>) : Dissolvable {
        override val isEmpty: Boolean get() = corners.isEmpty()
    }
}

/**
 * The corners of solid [body] one pick takes away together, a vertex picked or the two ends of an edge picked, with
 * the [edges] that say whether they stand out of the solid or into it.
 */
internal class CornersGone(val body: BodyId, val gone: List<Vertex>, val edges: (Body) -> List<Edge>)

/** What Dissolve takes of what is selected now ([Dissolvable]). */
internal fun Session.dissolvable(): Dissolvable = when (val picked = view.selection) {
    is Selection.Faces -> Dissolvable.Faces(picked.faces.takeIf { faces -> faces.all { made(it.name) != null } }.orEmpty())
    is Selection.Edges -> Dissolvable.Corners(
        picked.edges.takeIf { edges -> edges.all { it.edge.curve is Line && madeHere(it.faces) } }.orEmpty().map { key ->
            CornersGone(BodyId(key.body), listOf(key.edge.startVertex, key.edge.endVertex)) { listOf(key.edge) }
        },
    )
    is Selection.Vertices -> Dissolvable.Corners(
        picked.vertices.takeIf { vertices -> vertices.all { madeHere(it.faces) } }.orEmpty().map { key ->
            CornersGone(BodyId(key.body), listOf(key.vertex)) { it.edgesEnding(key.vertex) }
        },
    )
    else -> Dissolvable.Faces(emptyList())
}

/** Whether [faces], those an edge or a vertex picked lies on, are all made by elements of the part being edited. */
private fun Session.madeHere(faces: Collection<FaceName>): Boolean = faces.isNotEmpty() && faces.all { made(it) != null }

/** What made the face named [face], where it is an element of the part being edited. */
private fun Session.made(face: FaceName): Feature? = part.featureOrNull(makerOf(face))

/**
 * Dissolves what is selected ([dissolvable]) as one step to undo. Faces go from their solids, the faces round them
 * closing the gap. An edge or a vertex goes and the faces left are joined: one standing into the solid, by the faces
 * round it running on until they meet; one standing out of it, by one flat slope through the corners next to it.
 * Nothing of the Dissolve is kept (Model: operations): it leaves each solid's deleted faces, or a cutting plane held
 * to those corners by links (Model: things, Model: links). Where nothing can go, nothing changes, no step is left to
 * undo, and why is said.
 */
internal fun Session.dissolve() = oneStep.of {
    when (val taken = dissolvable()) {
        is Dissolvable.Faces -> dissolveFaces(taken.faces)
        is Dissolvable.Corners -> dissolveCorners(taken.corners)
    }
}

private fun Session.dissolveCorners(corners: List<CornersGone>) {
    val picked = view.selection
    val (next, made) = corners.fold(document to emptyList<FeatureId>()) { (next, made), corner ->
        val volume = evaluation.bodies[corner.body]
        val left = volume?.let { joined(it, corner) } ?: Rejoined.Refused(NOT_A_CORNER)
        val by = volume?.solid?.let { solid -> corner.edges(solid).firstNotNullOfOrNull { solid.facesOn(it).firstOrNull() } }
            ?.takeIf { made(it.name) != null }?.name
        when {
            volume == null || left is Rejoined.Refused || by == null -> {
                val at = volume?.let { corner.gone.map { gone -> it.point(gone.position) } }.orEmpty()
                view.refused = Problem((left as? Rejoined.Refused)?.why ?: NOT_A_CORNER, at = at, remedy = REMEDY)
                return
            }
            left is Rejoined.Closed -> next.part(active).deletingFaces(left.faces, corner.body, facesLevel(left.faces)).let { (added, id) ->
                next.updatingPart(active) { added } to made + id
            }
            else -> {
                val (sloped, id) = sloping(next, corner, left as Rejoined.Sloped, by) ?: return
                sloped to made + id
            }
        }
    }
    changeDocument(next)
    if (made.isNotEmpty()) madeWhole(made, picked)
}

/** [next] with a plane cutting [corner] off as [left], tied to the corners it goes through; null, saying why, where none can. */
private fun Session.sloping(next: Document, corner: CornersGone, left: Rejoined.Sloped, by: FaceName): Pair<Document, FeatureId>? {
    val cut = Cutting(Keep.BEHIND, targets = TargetScope(TargetMode.LISTED, listOf(corner.body)))
    val level = faceMoveLevel(by)
    val (plane, place) = tiedMade(ConstructionPick.Through(left.through), cutting = cut, level = level) ?: run {
        view.refused = Problem(NOT_A_CORNER, remedy = REMEDY)
        return null
    }
    val (added, id) = next.part(active).adding(Language.spoken.cuttingPlane(), plane, element = level)
    return next.updatingPart(active) { added }.tying(active, id, place(id)) to id
}

/** How the faces left are joined where corners go. */
private sealed interface Rejoined {
    /** The [faces] round the corners go and the faces round those run on until they meet. */
    class Closed(val faces: List<FaceName>) : Rejoined

    /** One flat face [through] three of the corners next to those that go, its front the side they stand on. */
    class Sloped(val through: List<Anchor>) : Rejoined

    class Refused(val why: String) : Rejoined
}

/**
 * How [volume]'s faces are joined where [corner]'s corners go: closed over where they stand into the solid, sloped where
 * they stand out of it. Where some of a vertex's edges stand in and some out, closed over, as far as the faces meet.
 */
private fun Session.joined(volume: Volume, corner: CornersGone): Rejoined {
    val solid = volume.solid
    val edges = corner.edges(solid)
    val ways = edges.map(solid::standsIn)
    val faces = edges.flatMap(solid::facesOn).distinct()
    return when {
        ways.isEmpty() || faces.isEmpty() -> Rejoined.Refused(NOT_A_CORNER)
        ways.any { it == null } -> Rejoined.Refused(SMOOTH)
        ways.any { it == true } -> Rejoined.Closed(faces.map { it.name })
        else -> solid.slopeOver(corner.gone)?.mapNotNull {
            cornerAt(active, corner.body, volume.point(it.position), evaluation.bodies.laidOutView())
        }?.takeIf { it.size == SLOPE_CORNERS }?.let(Rejoined::Sloped) ?: Rejoined.Refused(NO_SLOPE)
    }
}

/**
 * Three of the corners next to those that go ([gone]), far apart, in the order that puts [gone] in front of the flat
 * face through them; null where the corners next to them do not all lie in one flat face.
 */
private fun Body.slopeOver(gone: List<Vertex>): List<Vertex>? {
    val next = gone.flatMap { corner -> edgesEnding(corner).map { if (it.startVertex === corner) it.endVertex else it.startVertex } }
        .filter { beside -> gone.none { it === beside } }.distinct()
    val first = next.firstOrNull() ?: return null
    val second = next.maxBy { it.position.distanceTo(first.position) }
    val along = second.position - first.position
    val third = next.maxBy { ((it.position - first.position) cross along).length }
    val normal = along cross (third.position - first.position)
    val fit = Tolerance.DEFAULT.over(this).linear
    val flat = normal.length > fit * along.length && next.all { abs((it.position - first.position) dot normal.normalized()) <= fit }
    // A cutting plane's front is the side its normal looks to: the corners that go stand there, and what is behind is kept.
    val front = (gone.first().position - first.position) dot normal > 0
    return (if (front) listOf(first, second, third) else listOf(first, third, second)).takeIf { flat }
}

/**
 * Whether [edge] stands into the solid, its two faces meeting in a valley, not out of it, in a ridge; null where they
 * meet smoothly or it is not an edge of two faces.
 */
private fun Body.standsIn(edge: Edge): Boolean? {
    val (one, other) = facesOn(edge).takeIf { it.size == 2 } ?: return null
    val coedge = one.loops.firstNotNullOfOrNull { loop -> loop.coedges.firstOrNull { it.edge === edge } } ?: return null
    val along = edge.curve.derivative((edge.start + edge.end) / 2).normalized().let { if (coedge.forward) it else -it }
    // A face lies to the left of its loops' way round, seen from outside.
    val into = (one.normalAtMiddleOf(edge) cross along).normalized()
    val rise = other.normalAtMiddleOf(edge) dot into
    return (rise > 0).takeIf { abs(rise) > Tolerance.DEFAULT.angular }
}

private const val SLOPE_CORNERS = 3
private const val NOT_A_CORNER = "what is picked is not an edge or a vertex of a solid of this part"
private const val SMOOTH = "the faces meet smoothly along the edge, so there is no corner to dissolve"
private const val NO_SLOPE = "the corners next to it do not lie in one flat face, so no flat slope joins them"
private const val REMEDY = "dissolve the faces round it instead, or cut with a plane"
