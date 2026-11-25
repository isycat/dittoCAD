package dittocad.ui

import androidx.compose.material3.darkColorScheme
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.exchange.assemblyOf
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A part of an assembly opened from the whole: the other parts are placed where they stand from it behind the window,
 * the view standing where it stood, every other part drawn as it was, till they are; then the view goes there, every
 * point on its pixel, and the window moves none of them. A part of the RC buggy opened moved the 643 others' meshes on
 * the window's thread, 106 MB (2026-11-19). Counted, never timed.
 */
class PartOpenedPlacedBehindTest {
    // The window's work handed aside, run when the test says, as the measures' thread runs it.
    private val aside = ArrayDeque<() -> Unit>()

    // Evaluations held till the test says, where it asks for that, as the engine's come when they come.
    private val held = ArrayDeque<() -> Unit>()
    private var holding = false
    private val evaluations = object : Evaluations {
        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) = if (holding) {
            held.addLast { done(Result.success(work())) }
        } else {
            done(Result.success(work()))
        }

        override fun <T : Any> runAside(work: () -> T, done: (T) -> Unit) {
            aside.addLast { done(work()) }
        }

        override fun <T : Any> runBehind(work: () -> T, done: (T) -> Unit) = Unit

        override val hasBesides: Boolean get() = true
    }

    private fun runAside() {
        while (aside.isNotEmpty()) aside.removeFirst()()
    }

    private val text = StepExport.writeAssembly(
        "three",
        (0 until PARTS).map { i ->
            val along = Vec3(cos(PI / 5 * (i + 1)), sin(PI / 5 * (i + 1)), 0.0)
            StepPart(
                "Part $i",
                listOf(StepSolid("box$i", Solids.box(Vec3(10.0 + i, 4.0, 2.0), "box$i", Frame.WORLD).orThrow())),
                listOf(Frame(Vec3(30.0 * i, 5.0 * i, 1.0), along, Vec3.Z.cross(along))),
            )
        },
        "2026-11-19T00:00:00",
    )

    @Test
    fun theOtherPartsArePlacedBehindTheWindowAndTheViewGoesThereOnceTheyAre() {
        val session = Session(checkNotNull(assemblyOf(StepSplit.of(text, "three"), "three.step")), "three", evaluations = evaluations)
        session.view.enterPart(null)
        runAside()
        val opened = session.view.drawing
        val others = session.document.parts.map { it.id }.filter { it != session.seenAs }
        val part = others.last()
        val target = Vec3(12.0, 3.0, 4.0)
        val pixel = session.view.camera.project(session.viewFrame().inverse().point(target), WIDTH, HEIGHT)?.pixel
        session.view.enterPart(part)
        assertTrue(session.view.placing, "the others placed behind the window")
        val waiting = session.view.drawing
        // The part the whole was seen from is drawn among the others now, its meshes as they were drawn.
        val drawnBefore = opened.every.filter { opened.partOf(it.id) != part }.map { it.mesh }
        waiting.every.filter { waiting.partOf(it.id) != part }.forEach {
            assertTrue(drawnBefore.any { mesh -> mesh === it.mesh }, "${it.id} drawn as it was while the others are placed")
        }
        val pixelWaiting = session.view.camera.project(session.viewFrame().inverse().point(target), WIDTH, HEIGHT)?.pixel
        assertEquals(0.0, checkNotNull(pixelWaiting).distanceTo(checkNotNull(pixel)), 1e-6, "the view stands where it stood")

        runAside()
        assertTrue(!session.view.placing, "placed")
        assertEquals(session.joined().placements[part] ?: Transform.IDENTITY, session.viewFrame(), "the view stands at the part opened")
        // Every other part drawn as the measures' thread placed it: none moved on the window.
        val drawing = session.view.drawing
        drawing.every.filter { drawing.partOf(it.id) != part }.forEach {
            val id = drawing.partOf(it.id)
            val placed = session.placedAhead[id]?.bodies.orEmpty()
            assertTrue(placed.any { body -> body.mesh === it.mesh }, "${it.id} placed behind the window")
        }
        // Nothing picked lists none of the faces drawn: a large file's every face was named for its first drawing so.
        val shown = session.view.shown
        assertEquals(emptyList(), highlightedFaces(session, Selection.Empty))
        marksOf(
            shown,
            Highlights(
                emptyList(),
                emptyList(),
                emptySet(),
                whole = false,
            ),
            session.view.reacher(),
            darkColorScheme(),
            seeThrough = {
                false
            },
        )
        assertEquals(0L, shown.work.count, "faces named for nothing picked, or to mark the faces drawn")
        val pixelThere = session.view.camera.project(session.viewFrame().inverse().point(target), WIDTH, HEIGHT)?.pixel
        assertEquals(0.0, checkNotNull(pixelThere).distanceTo(checkNotNull(pixel)), 1e-6, "every point on its pixel")
    }

    /**
     * The view put elsewhere while the file opened is evaluated, as an assembly opens looked at whole: what the engine
     * placed comes placed for where the view stood, and is placed again behind the window before the window takes it in,
     * never by the window (the RC buggy's 642 parts, 74 MB in the frame its result came in, 2026-11-19).
     */
    @Test
    fun anEvaluationPlacedForWhereTheViewStoodIsPlacedAgainBehindTheWindowBeforeItIsTakenIn() {
        holding = true
        val session = Session(checkNotNull(assemblyOf(StepSplit.of(text, "three"), "three.step")), "three", evaluations = evaluations)
        session.view.enterPart(null)
        runAside()
        while (held.isNotEmpty()) held.removeFirst()()
        assertTrue(session.evaluated.parts.isEmpty(), "placed for where the view stood: not taken in yet")
        // Placed again, taken in; then the view goes to where the part it is seen from stands, the others placed so.
        repeat(2) {
            runAside()
            assertEquals(session.seenNow(), session.evaluated.framing?.first, "placed for where the view stands")
            val drawing = session.view.drawing
            val others = drawing.every.filter { ofAnotherPart(it.id) }
            assertTrue(others.isNotEmpty(), "the other parts drawn")
            others.forEach {
                val placed = session.placedAhead[drawing.partOf(it.id)]?.bodies.orEmpty()
                assertTrue(placed.any { body -> body.mesh === it.mesh }, "${it.id} placed behind the window")
            }
        }
    }

    /**
     * Parts opened one after another faster than the others are placed for each, as a check that looks into every part
     * of the RC buggy did (642 placings queued, five minutes of the measures' thread, 2026-11-25): only the placing for
     * where the view is to stand last is worked out, and the view goes there.
     */
    @Test
    fun partsOpenedOneAfterAnotherPlaceTheOthersOnceForTheLast() {
        val session = Session(checkNotNull(assemblyOf(StepSplit.of(text, "three"), "three.step")), "three", evaluations = evaluations)
        session.view.enterPart(null)
        runAside()
        val before = session.placingsAside.made
        val parts = session.document.parts.map { it.id }
        parts.forEach(session.view::enterPart)
        runAside()
        assertEquals(1, session.placingsAside.made - before, "placings worked out for ${parts.size} parts opened in a row")
        assertTrue(!session.view.placing, "placed")
        assertEquals(session.joined().placements[parts.last()] ?: Transform.IDENTITY, session.viewFrame(), "the view stands at the last")
    }

    private companion object {
        const val PARTS = 3
        const val WIDTH = 800
        const val HEIGHT = 600
    }
}
