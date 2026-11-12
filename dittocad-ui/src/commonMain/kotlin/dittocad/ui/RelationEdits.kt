package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.topology.Edge
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceTurnFeature
import dittocad.model.document.TurnAxis
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.levelFor
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import kotlin.math.abs
import kotlin.math.sign

/**
 * Sets the distance [move] sets to [wanted] millimetres: moves its face along its normal by what that takes, as a drag
 * of the face's own handle would, through what already moves the face, its maker's size or a face move of it, else a
 * new face move. Nothing is cut or replaced, and the change is one undo step. Where it cannot be set, why not.
 */
internal fun Session.setSpan(move: SpanMove, wanted: Double, current: Double): String? {
    val (maker, handles) = faceMoveHandles(this, move.face)
    val normal = move.face.face.normalAt(move.at)
    // How far the face goes out along its normal, and so how far each handle's length goes.
    val out = (wanted - current) / move.rate
    val reaching = handles.mapNotNull { handle ->
        val step = handle.axis?.let { (on, along) ->
            val radial = (move.at - on).let { it - along * (it dot along) }.normalized()
            normal dot radial
        } ?: (handle.direction dot normal).takeIf { abs(abs(it) - 1.0) <= ALONG }
        step?.let { handle to it }
    }.minByOrNull { (handle, _) -> handle.at.distanceTo(move.at) } ?: return NOTHING_MOVES
    val (handle, step) = reaching
    val changes = handle.drag(handle.length + out * step) ?: return "what sizes the face cannot take it that far"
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
    val opens = sign((drawn.from cross drawn.to) dot along)
    val turn = (wanted - drawn.turn) * opens
    val values = evaluation.parameters.inScope
    val face = FaceReference(turned.face.name.value)
    val about = TurnAxis.Edge(EdgeReference(face, FaceReference(still.face.name.value)))
    val existing = part.features.firstOrNull { feature ->
        (feature.definition as? FaceTurnFeature)?.let { it.face == face && it.about == about } == true && !feature.suppressed
    }
    if (existing == null) {
        val definition = FaceTurnFeature(face, about, Units.written.angle(turn))
        val (next, _) = part.adding(
            freeName(
                TURN_BASE,
                part.features.map {
                    it.name
                },
            ),
            definition,
            element = part.levelFor(definition, view.editing, evaluation),
        )
        change(next)
    } else {
        val definition = existing.definition as FaceTurnFeature
        val before = quantityOf(definition.angle, values, Dimension.ANGLE)?.value ?: return false
        update(existing.id) { it.copy(definition = definition.copy(angle = Units.written.angle(before + turn))) }
    }
    return true
}

/** The straight edge flat faces [one] and [other] share, where they share one. */
internal fun hingeOf(one: FaceKey, other: FaceKey): Edge? = one.takeIf { it.face.surface is Plane && other.face.surface is Plane }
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
    size to { expression: String ->
        lengthOf(expression, session.evaluation.parameters.inScope)?.let { session.setSpan(move, it, current) }?.let { why ->
            session.refuse(
                Problem("${relation.kind.label} cannot be $expression: $why", at = listOf(move.at), faces = listOf(move.face.face.name)),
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
                session.refuse(Problem("${kind.label} cannot be $expression: the turn of the face there has no angle to add to"))
            }
        }
        Unit
    }
}

/** [shown], the sizes to edit and what setting one does, with what relates two picked faces where typing a value sets it. */
internal fun withRelationSizes(
    session: Session,
    shown: Pair<List<DrivenSize>, (DrivenSize, String) -> Unit>,
): Pair<List<DrivenSize>, (DrivenSize, String) -> Unit> {
    val related = relationSizes(session)
    val (sizes, set) = shown
    return sizes + related.map { it.first } to { size, expression ->
        related.firstOrNull { it.first.key == size.key }?.second?.invoke(expression) ?: set(size, expression)
    }
}

/** The relations of two picked faces drawn on the model, most telling first and few (owner report 372). */
internal fun drawnRelations(session: Session): List<Relation> {
    val faces = (session.view.selection as? Selection.Faces)?.faces?.takeIf { it.size == 2 } ?: return emptyList()
    return relationsOf(session.view.shown, faces, Units.onModel).filter { it.drawn != null }.take(DRAWN_RELATIONS)
}

// A handle runs along a face's normal where their directions differ by less than this; relation sizes' keys start so.
private const val ALONG = 1e-9
private const val RELATION = "relation"
private const val NOTHING_MOVES = "nothing that sizes the face moves it along this distance"

// What a face turned by typing the angle it makes, or by its action, is named after.
internal const val TURN_BASE = "Turn"
