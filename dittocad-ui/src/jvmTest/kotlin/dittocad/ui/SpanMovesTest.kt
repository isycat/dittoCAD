package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Frames of a turn counted. */
private const val TURNS = 30

/**
 * A picked face's own sizes are set by moving the face each ends on: that move is found once for each span the face
 * shows in a scene, however many frames of a turn ask for it, and is what finding it afresh finds.
 */
class SpanMovesTest {
    private fun Session.top(): FaceKey = scene.faces.maxBy { (it.face.surface as? Plane)?.frame?.z?.z ?: -1.0 }

    @Test
    fun turningTheViewFindsEachSpansMoveOnceAndAsFoundAfresh() {
        val part = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
        val session = Session(part, "block")
        val top = session.top()
        val start = session.view.camera
        val spans = HashSet<Pair<Any, Any>>()
        val work = session.view.spanMoves.work.count
        repeat(TURNS) { step ->
            session.view.camera = start.orbited(0.11 * (step + 1), 0.05 * step)
            // The same sizes as a session that never turned finds for this view, found afresh.
            val fresh = Session(part, "afresh").also { it.view.camera = session.view.camera }
            val freshTop = fresh.top()
            val freshSizes = fresh.faceSizeFields(freshTop).map { it.first }
            session.faceSizeFields(top).map { it.first }.forEachIndexed { index, size ->
                val span = size as? Annotation.Span ?: return@forEachIndexed
                spans += span.from to span.to
                val kept = session.faceSpanSize(top, span, index)
                val again = fresh.faceSpanSize(freshTop, freshSizes[index] as Annotation.Span, index)
                assertEquals(again?.annotation, kept?.annotation, "turn $step, size $index")
            }
        }
        val found = session.view.spanMoves.work.count - work
        assertTrue(spans.isNotEmpty(), "the top shows its sizes")
        assertEquals(spans.size.toLong(), found, "moves found over $TURNS frames for ${spans.size} spans")
    }
}
