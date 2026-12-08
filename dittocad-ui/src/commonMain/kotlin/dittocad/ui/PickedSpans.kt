// It works out sizes where the first pick's solid stands and draws them where the pick is ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.evaluation.Problem
import dittocad.viewport.Annotation
import dittocad.viewport.InPart
import dittocad.viewport.placedBy
import dittocad.viewport.standingOf
import kotlin.math.abs

/**
 * The length of one picked straight edge, the radius of one picked round edge, or the distance between two picked
 * corners of one body, as a size to type into where it is drawn: setting it moves the face that ends it squarely, or
 * the round face whose radius it is, along its normal, as a face move; null where no face of the body does.
 */
internal fun Session.pickedSpanSize(): DrivenSize? = pickedSpan()?.let { (body, size) -> pickedSizesOf(listOf(size), listOf(body)) }
    ?.singleOrNull()

/**
 * Of [shown], sizes measured off what is picked on [bodies], those set by moving a face of one of them, each as a size to
 * type into where it is drawn: a span by the face that ends it squarely, a radius by the round face it is of.
 */
internal fun Session.pickedSizesOf(shown: List<Annotation>, bodies: List<String>): List<DrivenSize> =
    shown.mapIndexedNotNull { index, size -> pickedSizeOf(size, bodies, index) }

/** [size], the [index]th measured off what is picked on [bodies], as a size to type into, where moving a face sets it. */
internal fun Session.pickedSizeOf(size: Annotation, bodies: List<String>, index: Int): DrivenSize? {
    bodies.firstNotNullOfOrNull { moveOf(it, size) } ?: return null
    val label = if (size is Annotation.Radius) SizeField.RADIUS.label else SizeField.DISTANCE.label
    return lengthOf(size)?.let { DrivenSize(label, startingSize(it), size, measured = true, key = "$PICKED_SPAN $index") }
}

/** Sets [size], one [pickedSizesOf] gives, to [expression], moving the face that sets it: refused saying why where it cannot. */
internal fun Session.setPickedSpan(size: DrivenSize, expression: String) {
    val shown = size.annotation
    val current = lengthOf(shown) ?: return
    val move = pickedBodies().firstNotNullOfOrNull { moveOf(it, shown) }
        ?: return refuse(
            Problem(Language.spoken.cannotBe3(size.label, expression, NOTHING_ENDS), remedy = Language.spoken.pickAFaceThatEndsIt()),
        )
    setMoved(move, size.label, expression, current)
}

/** Whether [size] is one measured off what is picked, set by moving a face. */
internal fun pickedSpan(size: DrivenSize): Boolean = size.key.startsWith(PICKED_SPAN)

/** How long [size] is: a span's length, a radius. */
private fun lengthOf(size: Annotation): Double? = when (size) {
    is Annotation.Radius -> size.centre.distanceTo(size.to)
    is Annotation.Span -> size.from.distanceTo(size.to)
    else -> null
}

/** The bodies what is picked lies on. */
private fun Session.pickedBodies(): List<String> = when (val picked = view.selection) {
    is Selection.Edges -> picked.edges.map { it.body }
    is Selection.Vertices -> picked.vertices.map { it.body }
    is Selection.Faces -> picked.faces.map { it.body }
    else -> emptyList()
}.distinct()

/**
 * The body and the size drawn for what is picked, where it is one straight or round edge, or two corners of one body.
 */
private fun Session.pickedSpan(): Pair<String, Annotation>? = pickedSpanShown()?.at(SizeView(view.camera))

/** [pickedSpan], found once: a whole circle's radius drawn square to each view. Null where nothing picked is one. */
internal fun Session.pickedSpanShown(): ByView<Pair<String, Annotation>?>? = when (val picked = view.selection) {
    is Selection.Edges -> picked.edges.singleOrNull()?.takeIf { it.isAlong(Line::class) || it.isAlong(Circle::class) }?.let { key ->
        val faces = view.shown.facesOf(key.body).filter { it.name in key.faces }
        val sizes = edgeSizesFacing(listOf(view.shown.asDrawn(key)), { faces }, Units.onModel)
        ByView { view ->
            sizes(view.camera.facing).singleOrNull()?.takeIf { it is Annotation.Span || it is Annotation.Radius }?.let { key.body to it }
        }
    }
    is Selection.Vertices -> picked.vertices.takeIf { it.size == 2 && it[0].body == it[1].body }?.let { corners ->
        unturned(
            (vertexSizes(corners.map(view.shown::asDrawn), Units.onModel).singleOrNull() as? Annotation.Span)?.let {
                corners[0].body to
                    it
            },
        )
    }
    else -> null
}

/** The move that sets [size] on [body]: of the flat face that ends a span, or of the round face a radius is of. */
private fun Session.moveOf(body: String, drawn: Annotation): SpanMove? =
    // Drawn where its volume is placed, found where the volume stands: each of the body's faces is drawn alike.
    when (val size = view.shown.facesOf(body).firstOrNull()?.let(drawn::standingOf) ?: drawn) {
        is Annotation.Span -> spanEnd(body, size)
        is Annotation.Radius -> roundMoveOf(body, size)
        else -> null
    }

/** The flat face of [body] that ends [span] squarely, at its far end or else its near one, and its move there. */
private fun Session.spanEnd(body: String, span: Annotation.Span): SpanMove? {
    if (toolOf(body) != null) return null
    val faces = view.shown.facesOf(body).filter { it.isOn(Plane::class) }
    fun at(from: Vec3, to: Vec3) =
        faces.filter { abs((it.face.surface as Plane).signedDistance(to)) <= ON_END }.firstNotNullOfOrNull { spanMove(it, from, to) }
    return at(span.from, span.to) ?: at(span.to, span.from)
}

private val PICKED_SPAN: String get() = Language.spoken.pickedSpan()
private const val ON_END = 1e-6
private val NOTHING_ENDS: String get() = Language.spoken.noFaceSquareToItEnds()
