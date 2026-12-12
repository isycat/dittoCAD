package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.FaceKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A box's side dragged out by its arrow keeps its sizes as the box's in every state between the drag's steps and the
 * engine's results (TEST-12): whichever of the engine's pieces of work has come and whichever has not, the side's
 * size fields are those it had, each driven by the number it was driven by. A step whose result came after a later
 * step was asked was shown with the face picked still the last result's: its sizes, placed on the one shown, matched
 * none, and Width and Height read as the face's own.
 */
class SideDragSizesTest {
    private val waiting = ArrayDeque<() -> Unit>()
    private val engine = object : Evaluations {
        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) {
            waiting.addLast { done(ended(work)) }
        }
        override fun <T : Any> runAside(work: () -> T, done: (T) -> Unit) {
            waiting.addLast { done(work()) }
        }
    }

    private fun Session.picked(): FaceKey = (view.selection as Selection.Faces).faces.single()

    /** Which of the picked face's sizes a number drives, by label, and which it shows as its own. */
    private fun Session.fields(): List<String> =
        faceSizeFields(picked()).map { (_, size) -> size?.takeUnless { it.measured }?.label ?: "own" }

    @Test
    fun aSideDraggedKeepsItsSizesAsTheBoxsInEveryInterleaving() {
        val wrong = mutableListOf<String>()
        // Each step, the engine's waiting work given oldest first, newest first, or only part of it, before the next.
        for (order in 0 until ORDERS) {
            waiting.clear()
            val session = box()
            val before = session.fields()
            val held = assertNotNull(session.holdPickedFace(), "the side shows its arrow")
            repeat(STEPS) { step ->
                held.to(STEP * (step + 1))
                when ((order + step) % ORDERS) {
                    0 -> while (waiting.isNotEmpty()) waiting.removeFirst()()
                    1 -> while (waiting.isNotEmpty()) waiting.removeLast()()
                    2 -> waiting.removeFirstOrNull()?.invoke()
                    else -> Unit
                }
                session.fields().takeIf { it != before }?.let { wrong += "order $order step $step: $it" }
            }
            held.end()
            while (waiting.isNotEmpty()) waiting.removeFirst()()
            session.fields().takeIf { it != before }?.let { wrong += "order $order let go: $it" }
        }
        assertEquals(emptyList(), wrong, "the side's sizes as they were")
    }

    @Test
    fun aStepThatComesAfterALaterOneWasAskedKeepsTheSidesSizes() {
        waiting.clear()
        val session = box()
        val before = session.fields()
        val held = assertNotNull(session.holdPickedFace(), "the side shows its arrow")
        assertTrue(held.to(STEP), "the side drags")
        assertTrue(held.to(2 * STEP), "and drags on, the first step not come")
        // The first step's result comes, the second still asked: it is shown, and the side picked is its side.
        waiting.removeFirst()()
        assertEquals(before, session.fields(), "the first step shown, the second asked")
        while (waiting.isNotEmpty()) waiting.removeFirst()()
        assertEquals(before, session.fields(), "the second come")
        held.end()
        while (waiting.isNotEmpty()) waiting.removeFirst()()
        assertEquals(before, session.fields(), "let go")
    }

    /** A 40 by 60 mm box 20 mm tall with one of its upright sides picked, every piece of the engine's work given. */
    private fun box(): Session {
        val session = Session(
            Part().adding("box", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "60 mm"), "20 mm")).first,
            "box",
            null,
            engine,
        )
        while (waiting.isNotEmpty()) waiting.removeFirst()()
        val side = session.evaluation.solids.getValue(BodyId("F1")).faces.first { face ->
            (face.surface as? Plane)?.frame?.z?.z?.let { abs(it) < LEVEL } == true
        }
        session.view.select(Selection.Faces(listOf(FaceKey("F1", side))))
        while (waiting.isNotEmpty()) waiting.removeFirst()()
        return session
    }

    private companion object {
        const val ORDERS = 4
        const val STEPS = 12
        const val STEP = 0.5
        const val LEVEL = 1e-9
    }
}
