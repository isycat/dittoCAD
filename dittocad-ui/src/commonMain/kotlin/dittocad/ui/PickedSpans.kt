package dittocad.ui

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.model.evaluation.Problem
import dittocad.viewport.Annotation
import kotlin.math.abs

/**
 * The length of one picked straight edge, or the distance between two picked corners of one body, as a size to type into
 * where it is drawn: setting it moves the flat face that ends it squarely along its normal, as a face move; null where
 * no face of the body ends it so.
 */
internal fun Session.pickedSpanSize(): DrivenSize? {
    val (body, span) = pickedSpan() ?: return null
    spanEnd(body, span) ?: return null
    return DrivenSize(SizeField.DISTANCE.label, startingSize(span.from.distanceTo(span.to)), span, measured = true, key = PICKED_SPAN)
}

/** Sets [size], a picked edge's length or two picked corners' distance, to [expression]: refused saying why where it cannot. */
internal fun Session.setPickedSpan(size: DrivenSize, expression: String) {
    val (body, span) = pickedSpan()?.takeIf { it.second == size.annotation } ?: return
    val move = spanEnd(body, span) ?: return refuse(Problem("${size.label} cannot be $expression: $NOTHING_ENDS"))
    val wanted = lengthOf(expression, evaluation.parameters.inScope) ?: return
    setSpan(move, wanted, span.from.distanceTo(span.to))?.let { why ->
        refuse(Problem("${size.label} cannot be $expression: $why", at = listOf(move.at), faces = listOf(move.face.face.name)))
    }
}

/** Whether [size] is a picked edge's length or two picked corners' distance. */
internal fun pickedSpan(size: DrivenSize): Boolean = size.key == PICKED_SPAN

/** The body and the span drawn for what is picked, where it is one straight edge or two corners of one body. */
private fun Session.pickedSpan(): Pair<String, Annotation.Span>? = when (val picked = view.selection) {
    is Selection.Edges -> picked.edges.singleOrNull()?.takeIf { it.edge.curve is Line }?.let { key ->
        val faces = view.shown.faces.filter { it.body == key.body && it.face.name in key.faces }
        (edgeSizes(listOf(key), { faces }, view.camera.facing, Units.onModel).singleOrNull() as? Annotation.Span)?.let { key.body to it }
    }
    is Selection.Vertices -> picked.vertices.takeIf { it.size == 2 && it[0].body == it[1].body }?.let { corners ->
        (vertexSizes(corners, Units.onModel).singleOrNull() as? Annotation.Span)?.let { corners[0].body to it }
    }
    else -> null
}

/** The flat face of [body] that ends [span] squarely, at its far end or else its near one, and its move there. */
private fun Session.spanEnd(body: String, span: Annotation.Span): SpanMove? {
    if (toolOf(body) != null) return null
    val faces = view.shown.faces.filter { it.body == body && it.face.surface is Plane }
    fun at(from: dittocad.kernel.math.Vec3, to: dittocad.kernel.math.Vec3) =
        faces.filter { abs((it.face.surface as Plane).signedDistance(to)) <= ON_END }.firstNotNullOfOrNull { spanMove(it, from, to) }
    return at(span.from, span.to) ?: at(span.to, span.from)
}

private const val PICKED_SPAN = "picked span"
private const val ON_END = 1e-6
private const val NOTHING_ENDS = "no flat face square to it ends it, so nothing moves along it"
