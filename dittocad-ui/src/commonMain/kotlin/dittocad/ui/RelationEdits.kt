// It works out moves where the faces' solid stands and draws them where the faces are ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.FeatureId
import dittocad.model.document.RotationAxis
import dittocad.model.document.lastRotationAbout
import dittocad.model.document.rotatingFace
import dittocad.model.document.rotationHolderOf
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.levelFor
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.Scene
import dittocad.viewport.Work
import dittocad.viewport.drawnAlong
import dittocad.viewport.drawnAt
import dittocad.viewport.standingOf
import kotlin.math.abs
import kotlin.math.sign

/**
 * Sets the distance [move] sets to [wanted] millimetres: moves its face along its normal by what that takes, as a drag
 * of the face's own handle would, through what already moves the face, its maker's size or a face move of it, else a
 * new face move. Nothing is cut or replaced, and the change is one undo step. Where it cannot be set, why not.
 */
internal fun Session.setSpan(move: SpanMove, wanted: Double, current: Double): String? {
    val (maker, handles) = faceMoveHandles(this, move.face)
    // The handles stand where the face is drawn: the move's point and normal, found where its solid stands, are drawn there too.
    val at = move.face.drawnAt(move.at)
    val normal = move.face.drawnAlong(move.face.face.normalAt(move.at))
    // How far the face goes out along its normal, and so how far each handle's length goes.
    val out = (wanted - current) / move.rate
    val reaching = handles.mapNotNull { handle ->
        val step = handle.axis?.let { (on, along) ->
            val radial = (at - on).let { it - along * (it dot along) }.normalized()
            normal dot radial
        } ?: (handle.direction dot normal).takeIf { abs(abs(it) - 1.0) <= ALONG }
        step?.let { handle to it }
    }.minByOrNull { (handle, _) -> handle.at.distanceTo(at) } ?: return NOTHING_MOVES
    val (handle, step) = reaching
    val changes = handle.drag(handle.length + out * step) ?: return Language.spoken.whatSizesTheFaceCannotTake()
    dragTo(maker, changes)
    return null
}

/**
 * Sets the angle between flat faces [still] and [turned], drawn as [drawn], to [wanted] radians: turns [turned] about
 * the straight edge they share, through the turn of it about [still] there is, else a new one. False where they share
 * no straight edge.
 */
internal fun Session.setTurn(still: FaceKey, turned: FaceKey, drawn: Annotation.Angle, wanted: Double): Boolean {
    val hinge = hingeOf(still, turned) ?: return false
    val forward = turned.face.loops.flatMap { it.coedges }.first { it.edge == hinge }.forward
    val along = (hinge.endVertex.position - hinge.startVertex.position).normalized() * if (forward) 1.0 else -1.0
    // Turning the face the right-handed way about its edge opens the angle where its arm lies that way round from the other.
    val opens = sign((drawn.from cross drawn.to) dot view.shown.asDrawn(turned).drawnAlong(along))
    val turn = (wanted - drawn.turn) * opens
    val values = evaluation.parameters.inScope
    val face = FaceReference(turned.name.value)
    val about = RotationAxis.Edge(EdgeReference(face, FaceReference(still.name.value)))
    // The face's rotation about the edge, an attribute of what it belongs to, set by as much more as it is turned.
    val last = part.rotationHolderOf(face, about)?.lastRotationAbout(face, about)
    val before = last?.let { quantityOf(it.angle, values, Dimension.ANGLE)?.value ?: return false } ?: 0.0
    val rotation = FaceRotation(face, about, Units.written.angle(before + turn))
    change(part.rotatingFace(rotation, part.levelFor(FaceMoveFeature(face, "0 mm"), view.editing, evaluation)))
    return true
}

/** The straight edge flat faces [one] and [other] share, where they share one. */
internal fun hingeOf(one: FaceKey, other: FaceKey): Edge? = one.takeIf { it.isOn(Plane::class) && other.isOn(Plane::class) }
    ?.face?.edges?.firstOrNull { edge -> edge.curve is Line && other.face.edges.any { it == edge } }

/**
 * The distances relating two picked faces that typing a value sets, as sizes to edit in place where they are drawn,
 * each with what setting it does; the rest of [drawnRelations] stand as they are.
 */
internal fun relationSizes(session: Session): List<Pair<DrivenSize, (String) -> Unit>> = drawnRelations(session).mapNotNull { relation ->
    (relation.drawn as? Annotation.Angle)?.let { return@mapNotNull angleSize(session, relation.kind, it) }
    val span = relation.drawn as? Annotation.Span ?: return@mapNotNull null
    val move = relation.move ?: return@mapNotNull null
    val current = span.from.distanceTo(span.to)
    val size = DrivenSize(relation.kind.label, startingSize(current), span, measured = true, key = "$RELATION ${relation.kind.name}")
    // A distance a link keeps is that link's to set, never fought by a move of its own.
    val faces = (session.view.selection as? Selection.Faces)?.faces.orEmpty()
    val linked = faces.takeIf { relation.kind == RelationKind.BETWEEN_PLANES && it.size == 2 }
        ?.let { (one, other) -> session.distanceLinked(one, other) }
    if (linked != null) return@mapNotNull size to { expression: String -> session.settingOffset(linked, expression) }
    size to { expression: String ->
        lengthOf(expression, session.evaluation.parameters.inScope)?.let { session.setSpan(move, it, current) }?.let { why ->
            session.refuse(
                Problem(
                    Language.spoken.cannotBe4(relation.kind.label, expression, why),
                    at = listOf(move.at),
                    faces = listOf(move.face.name),
                ),
            )
        }
        Unit
    }
}

/** The angle between two picked flat faces that meet along a straight edge, to type: setting it turns the second. */
private fun angleSize(session: Session, kind: RelationKind, drawn: Annotation.Angle): Pair<DrivenSize, (String) -> Unit>? {
    val (still, turned) = (session.view.selection as? Selection.Faces)?.faces ?: return null
    hingeOf(still, turned) ?: return null
    val size = DrivenSize(
        kind.label,
        Units.written.angle(drawn.turn),
        drawn,
        measured = true,
        dimension = Dimension.ANGLE,
        key = "$RELATION ${kind.name}",
    )
    return size to { expression: String ->
        quantityOf(expression, session.evaluation.parameters.inScope, Dimension.ANGLE)?.let {
            if (!session.setTurn(still, turned, drawn, it.value)) {
                session.refuse(
                    Problem(
                        Language.spoken.cannotBeTheRotationOfThe(kind.label, expression),
                        remedy = Language.spoken.setTheAngleOnTheElement(),
                    ),
                )
            }
        }
        Unit
    }
}

/**
 * A picked face's own size [span] that no number drives, as a size to type into where it is drawn: setting it moves the
 * face at one of its ends along its normal, as a face move; null where no face of the body ends it squarely.
 */
internal fun Session.faceSpanSize(face: FaceKey, span: Annotation.Span, index: Int): DrivenSize? = spanMoveOf(face, span)?.let {
    DrivenSize(SizeField.DISTANCE.label, startingSize(span.from.distanceTo(span.to)), span, measured = true, key = "$FACE_SPAN $index")
}

/**
 * Sets [size], shown for picked [face], edge or corners, or for [feature], to [expression]: a face's own size, an edge's
 * length or radius, or two corners' distance by moving a face, else its number.
 */
internal fun Session.setShownSize(face: FaceKey?, feature: FeatureId?, size: DrivenSize, expression: String) {
    when {
        pickedSpan(size) -> setPickedSpan(size, expression)
        face != null && size.key.startsWith(FACE_SPAN) -> setFaceSpan(face, size, expression)
        face != null && faceRound(size) -> setFaceRadius(face, size, expression)
        else -> feature?.let { setDrivenSize(it, size, expression, on = face) }
    }
}

/** Sets the length [move] sets, now [current], named [label], to [expression]; refused saying why where it cannot. */
internal fun Session.setMoved(move: SpanMove, label: String, expression: String, current: Double) {
    val wanted = lengthOf(expression, evaluation.parameters.inScope) ?: return
    setSpan(move, wanted, current)?.let { why ->
        refuse(
            Problem(
                Language.spoken.cannotBe5(label, expression, why),
                at = listOf(move.at),
                faces = listOf(move.face.name),
                remedy = REACHABLE,
            ),
        )
    }
}

/** Sets [size], one of [face]'s own sizes no number drives, to [expression], moving the face it ends on; refused saying why. */
internal fun Session.setFaceSpan(face: FaceKey, size: DrivenSize, expression: String) {
    val span = size.annotation as? Annotation.Span ?: return
    val move =
        spanMoveOf(face, span)
            ?: return refuse(
                Problem(
                    Language.spoken.cannotBe2(size.label, expression, NOTHING_MOVES),
                    remedy = Language.spoken.sizeItOnTheElementThat2(),
                ),
            )
    setMoved(move, size.label, expression, span.from.distanceTo(span.to))
}

/**
 * The face of [face]'s body that ends [span] squarely, at its far end or else its near one, and its move there; where a
 * round runs between [face] and the face square to the span past its end, as a fillet does, that face, so the span is
 * set as pulling that face sets it (regression case 513).
 */
private fun Session.spanMoveOf(face: FaceKey, span: Annotation.Span): SpanMove? =
    view.spanMoves.of(view.shown, face, span) { spanMoveFound(face, span) }

/**
 * The moves that set picked faces' own sizes, found once for each scene, face and span: each frame of a turn asks them
 * again of the spans a picked face shows, and each looked over every flat face of the face's body (MiniSB, a face
 * dragged while turning: 5.5 MB in 70 frames).
 */
internal class SpanMoves {
    private var scene: Scene? = null
    private val found = HashMap<Triple<FaceKey, Vec3, Vec3>, Found>()

    /** How many moves have been found since this was made, not taken from those found before. */
    val work = Work()

    private class Found(val move: SpanMove?)

    fun of(scene: Scene, face: FaceKey, span: Annotation.Span, find: () -> SpanMove?): SpanMove? {
        if (scene !== this.scene || found.size >= MOST_SPAN_MOVES) {
            this.scene = scene
            found.clear()
        }
        return found.getOrPut(Triple(face, span.from, span.to)) {
            work.add()
            Found(find())
        }.move
    }
}

// The spans a scene's moves are kept for before they are found afresh: a few picked faces' few sizes each.
private const val MOST_SPAN_MOVES = 64

private fun Session.spanMoveFound(face: FaceKey, drawn: Annotation.Span): SpanMove? {
    // Found where the face's solid stands, the span drawn where the face is gone back there.
    val span = drawn.standingOf(view.shown.asDrawn(face)) as Annotation.Span
    val faces = view.shown.facesOf(face.body)
    val others = faces.filter { it != face && it.isOn(Plane::class) && toolOf(it.body) == null }
    fun at(from: Vec3, to: Vec3) = others.filter { abs((it.face.surface as Plane).signedDistance(to)) <= ON_PLANE }
        .sortedByDescending { other -> other.face.edges.any { it in face.face.edges } }
        .firstNotNullOfOrNull { spanMove(it, from, to) }
    // The faces one round away: those sharing an edge with a face, not flat, that shares one with [face].
    val rounds = faces.filter { it != face && !it.isOn(Plane::class) && it.face.edges.any { edge -> edge in face.face.edges } }
    fun pastRound(from: Vec3, to: Vec3): SpanMove? {
        val along = (to - from).takeIf { it.length > ON_PLANE }?.normalized() ?: return null
        return others.filter { other -> rounds.any { round -> round.face.edges.any { it in other.face.edges } } }
            .mapNotNull { other ->
                val plane = other.face.surface as Plane
                val past = -plane.signedDistance(to) / (plane.frame.z dot along)
                spanMove(other, from, to + along * past)?.takeIf { past > 0.0 }?.let { it to past }
            }.minByOrNull { it.second }?.first
    }
    return at(span.from, span.to) ?: at(span.to, span.from) ?: pastRound(span.from, span.to) ?: pastRound(span.to, span.from)
}

/**
 * [shown], the sizes to edit and what setting one does, with [relations], what relates two picked faces where typing a
 * value sets it ([relationSizes]), and the move typed for a picked face among [handles], the handles shown.
 */
internal fun withRelationSizes(
    session: Session,
    shown: Pair<List<DrivenSize>, (DrivenSize, String) -> Unit>,
    relations: List<Pair<DrivenSize, (String) -> Unit>>,
    handles: Pair<FeatureId?, List<Handle>>?,
): Pair<List<DrivenSize>, (DrivenSize, String) -> Unit> {
    val moved = faceMoveSize(session, handles)
    val typed = if (moved == null) relations else relations + moved
    val tapped = session.view.editingSize?.let { tappedSize(session, handles, shown.first + typed.map { it.first }) }
    val related = if (tapped == null) typed else typed + tapped
    // Nothing related, as almost always: what was shown, as it was, with no new list or setter for each frame it turns.
    if (related.isEmpty()) return shown
    val (sizes, set) = shown
    return sizes + related.map { it.first } to { size, expression ->
        related.firstOrNull { it.first.key == size.key }?.second?.invoke(expression) ?: set(size, expression)
    }
}

/** The relations of two picked faces drawn on the model, most telling first and few (regression case 372). */
internal fun drawnRelations(session: Session): List<Relation> {
    val faces = (session.view.selection as? Selection.Faces)?.faces?.takeIf { it.size == 2 } ?: return emptyList()
    return relationsOf(session.view.shown, faces, Units.onModel).filter { it.drawn != null }.take(DRAWN_RELATIONS)
}

// A handle runs along a face's normal where their directions differ by less than this; relation sizes' keys start so.
private const val ALONG = 1e-9
private const val RELATION = "relation"
private val FACE_SPAN: String get() = Language.spoken.faceSpan()
private const val ON_PLANE = 1e-6
private val NOTHING_MOVES: String get() = Language.spoken.nothingThatSizesTheFaceMoves()

// What a face turned by typing the angle it makes, or by its action, is named after.
