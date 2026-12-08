package dittocad.ui

import dittocad.model.evaluation.Problem
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import dittocad.viewport.standingOf

/**
 * A picked face's own radius [radius] that no number drives, as a size to type into where it is drawn: setting it moves
 * the round face of the body whose radius it is out from its axis or in toward it, as a face move; null where no round
 * face but [face] itself has it, whose own handle sets it.
 */
internal fun Session.faceRadiusSize(face: FaceKey, radius: Annotation.Radius, index: Int): DrivenSize? =
    roundMoveOf(face.body, ownOf(face, radius)) { it != face }?.let {
        DrivenSize(
            SizeField.RADIUS.label,
            startingSize(radius.centre.distanceTo(radius.to)),
            radius,
            measured = true,
            key = "$FACE_ROUND $index",
        )
    }

/**
 * The round face of [body] that [radius] is the radius of, among those [taking] takes, and its move where the radius
 * meets it: a cylinder's or a sphere's, moved along its normal there. Null where none is, or [body] is a tool volume.
 */
internal fun Session.roundMoveOf(body: String, radius: Annotation.Radius, taking: (FaceKey) -> Boolean = { true }): SpanMove? {
    if (toolOf(body) != null) return null
    // Only a face [spanMove] moves is asked whether the radius meets it: finding a point on a B-spline face, which none
    // moves, took the first pick of the RC buggy's round faces 72 ms on the window's thread (PC, 2026-11-26).
    return view.shown.facesOf(body).filter { taking(it) && movesBySpan(it) && onFaceOf(it)(radius.to) }
        .firstNotNullOfOrNull { spanMove(it, radius.centre, radius.to) }
}

/** Sets [size], one of [face]'s own radii no number drives, to [expression], moving the round face it is of; refused saying why. */
internal fun Session.setFaceRadius(face: FaceKey, size: DrivenSize, expression: String) {
    val radius = size.annotation as? Annotation.Radius ?: return
    val move =
        roundMoveOf(face.body, ownOf(face, radius)) { it != face }
            ?: return refuse(
                Problem(
                    Language.spoken.cannotBe2(size.label, expression, NOTHING_MOVES),
                    remedy = Language.spoken.sizeItOnTheElementThat(),
                ),
            )
    setMoved(move, size.label, expression, radius.centre.distanceTo(radius.to))
}

// [radius], drawn where [face] is, where its solid stands, where its round faces are found.
private fun Session.ownOf(face: FaceKey, radius: Annotation.Radius) = radius.standingOf(view.shown.asDrawn(face)) as Annotation.Radius

/** Whether [size] is one of a picked face's own radii. */
internal fun faceRound(size: DrivenSize): Boolean = size.key.startsWith(FACE_ROUND)

private val FACE_ROUND: String get() = Language.spoken.faceRound()
private val NOTHING_MOVES: String get() = Language.spoken.noRoundFaceOfItMoves()
