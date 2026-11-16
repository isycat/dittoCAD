package dittocad.ui

import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Projection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * A document opens at once and is evaluated where every edit is, off the window's thread (the Wabeco file held the
 * window for its whole evaluation and meshing): until its result comes the tab is open with nothing in it, and when it
 * comes the model shows, framed.
 */
class OpeningElsewhereTest {
    /** Work held until [deliver] runs it, as the engine's thread holds it until it is done. */
    private class Held : Evaluations {
        val waiting = ArrayDeque<() -> Unit>()

        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) {
            waiting.addLast { done(ended(work)) }
        }

        fun deliver() {
            while (waiting.isNotEmpty()) waiting.removeFirst()()
        }
    }

    private val part = Part().adding(
        "block",
        ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"),
    ).first

    @Test
    fun aDocumentOpensBeforeItIsEvaluatedAndShowsFramedWhenItIs() {
        val held = Held()
        val session = Session(part, "block", evaluations = held)
        assertTrue(session.evaluating)
        assertTrue(session.scene.bodies.isEmpty(), "nothing shown until it is evaluated")
        assertEquals(Loading(meshed = 0, of = null), session.loading, "and shows it is under way, never silent")
        val unframed = session.view.camera
        held.deliver()
        assertFalse(session.evaluating)
        assertEquals(null, session.loading)
        assertEquals(1, session.scene.bodies.size)
        assertNotEquals(unframed, session.view.camera, "framed on the model")
        assertEquals(Session(part, "block").view.camera, session.view.camera, "as one evaluated at once frames it")
    }

    @Test
    fun theViewSettingsAppliedAsTheTabOpensStillLeaveItFramedOnTheModel() {
        val held = Held()
        val session = Session(part, "block", evaluations = held)
        // As the window applies the user's view settings to a tab it opens.
        session.view.camera = session.view.camera.copy(projection = Projection.ORTHOGRAPHIC, orthoWhenFaceOn = true)
        held.deliver()
        val framed = Session(part, "block").view.camera
        assertEquals(framed.target to framed.distance, session.view.camera.target to session.view.camera.distance, "framed")
        assertEquals(Projection.ORTHOGRAPHIC, session.view.camera.projection, "as the settings say")
    }

    @Test
    fun aCameraMovedWhileItWaitsIsLeftWhereItWasMoved() {
        val held = Held()
        val session = Session(part, "block", evaluations = held)
        val turned = session.view.camera.copy(yaw = session.view.camera.yaw + 1.0)
        session.view.camera = turned
        held.deliver()
        assertEquals(turned, session.view.camera)
    }
}
