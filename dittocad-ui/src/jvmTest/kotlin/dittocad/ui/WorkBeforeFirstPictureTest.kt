package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.ModelFrame
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.jetbrains.skia.Canvas
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What an opening does before the model's first picture: its evaluation alone, whatever else is asked for (counted, never timed). */
class WorkBeforeFirstPictureTest {
    @Test
    fun nothingNobodyWaitsForRunsBeforeTheFirstPicture() {
        val few = askedBefore(volumes = 2)
        val many = askedBefore(volumes = 12)
        assertEquals(Asked(runs = 1, behind = 0), few)
        assertEquals(few, many, "whatever the size of the document")
    }

    @Test
    fun whatWasKeptIsHandedOnInOrderOnceThePictureShows() = runBlocking {
        val counted = CountedEvaluations()
        val workspace = Workspace(evaluations = counted, modelDrawing = NothingDrawn)
        val opened = Session(blocks(2), "blocks", evaluations = workspace.evaluations)
        workspace.open(opened)
        counted.evaluate()
        val done = mutableListOf<String>()
        workspace.evaluations.runBehind({ "first" }) { done += it }
        workspace.evaluations.ofOneDocument().runOpeningBehind({ "second" }) { done += it }
        workspace.oncePictured { done += "third" }
        val handing = launch(start = CoroutineStart.UNDISPATCHED) { workspace.handOnOncePictured() }
        settle()
        assertTrue(done.isEmpty() && counted.behind == 0, "ran before the picture: $done")
        opened.view.presented = true
        settle()
        assertEquals(listOf("first", "second", "third"), done)
        workspace.oncePictured { done += "fourth" }
        assertEquals("fourth", done.last(), "at once from then on")
        handing.cancel()
    }

    @Test
    fun whatWasKeptIsHandedOnWhereTheUserGoesBackToTheStartPage() = runBlocking {
        val workspace = Workspace(evaluations = CountedEvaluations(), modelDrawing = NothingDrawn)
        workspace.open(Session(blocks(1), "blocks", evaluations = workspace.evaluations))
        var done = 0
        workspace.oncePictured { done++ }
        val handing = launch(start = CoroutineStart.UNDISPATCHED) { workspace.handOnOncePictured() }
        settle()
        assertEquals(0, done)
        workspace.show(Tab.Start)
        settle()
        assertEquals(1, done)
        handing.cancel()
    }

    @Test
    fun aSurfaceThatCannotDrawIsNotWaitedFor() {
        val counted = CountedEvaluations()
        val workspace = Workspace(evaluations = counted, modelDrawing = CannotDraw)
        workspace.open(Session(blocks(1), "blocks", evaluations = workspace.evaluations))
        counted.evaluate()
        assertFalse(workspace.drawsFirstPicture, "no Drawing card stands over what says why there is no model")
        var done = 0
        workspace.oncePictured { done++ }
        assertEquals(1, done)
    }

    @Test
    fun aFileOpenAlreadyIsNeverWarmedUpOver() = runBlocking {
        val workspace = Workspace(Session(blocks(1), "blocks"))
        var frames = 0
        InterfaceWarmUp().runUntilOpened(workspace) { frames++ }
        assertEquals(0, frames)
    }

    private data class Asked(val runs: Int, val behind: Int)

    private fun askedBefore(volumes: Int): Asked {
        val counted = CountedEvaluations()
        val workspace = Workspace(evaluations = counted, modelDrawing = NothingDrawn)
        val opened = Session(blocks(volumes), "blocks", evaluations = workspace.evaluations)
        workspace.open(opened)
        assertTrue(opened.evaluating, "in front before its model is made, as a file named at launch")
        counted.evaluate()
        assertEquals(volumes, opened.view.shown.bodies.size, "its model is made")
        val before = Asked(counted.runs, counted.behind)
        opened.view.presented = true
        workspace.oncePictured { }
        assertTrue(counted.behind > 0, "what was kept, as meshing for a print ahead, runs once the picture shows")
        return before
    }

    private suspend fun settle() {
        Snapshot.sendApplyNotifications()
        repeat(TURNS) { yield() }
    }

    private fun blocks(count: Int): Part = (0 until count).fold(Part()) { part, at ->
        part.adding("block $at", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
    }

    /** Counts what is asked of it, and evaluates once told to ([evaluate]): as with threads beside the caller, so all is asked for. */
    private class CountedEvaluations : Evaluations {
        var runs = 0
        var behind = 0
        override val hasBesides = true
        private val asked = ArrayDeque<() -> Unit>()

        fun evaluate() {
            while (true) (asked.removeFirstOrNull() ?: return)()
        }

        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) {
            runs++
            asked += { done(ended(work)) }
        }

        override fun <T : Any> runBehind(work: () -> T, done: (T) -> Unit) {
            behind++
            done(work())
        }
    }

    /** A surface with no graphics to draw with, as in a browser that has none. */
    private object CannotDraw : ModelSurface by NothingDrawn {
        override val draws get() = false
    }

    /** A surface whose first picture comes when the test says so. */
    private object NothingDrawn : ModelSurface {
        override val frameRate = FrameRate("Test")

        override fun draw(canvas: Canvas, frame: ModelFrame, ready: () -> Unit) = Unit

        @Composable
        override fun Host(modifier: Modifier) = Unit
    }

    private companion object {
        /** Turns of the event loop enough for a change to reach whoever collects it. */
        const val TURNS = 4
    }
}
