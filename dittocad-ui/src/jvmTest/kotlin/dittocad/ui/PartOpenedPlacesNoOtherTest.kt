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
 * A part of an assembly opened from the whole, and left again: the other parts stand where the assembly places them
 * whatever part the view stands in, drawn as they were, by the same volumes and meshes, and the view's frame carries
 * them as they are drawn. Only the part opened and the part the whole was seen from change how they are drawn; every
 * point stays on its pixel. Each part of the RC buggy opened or left placed the 641 others again and found their picks
 * again, 320 MB (PERF-67). Counted, never timed.
 */
class PartOpenedPlacesNoOtherTest {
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
        "parts",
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

    private fun opened(): Session =
        Session(checkNotNull(assemblyOf(StepSplit.of(text, "parts"), "parts.step")), "parts", evaluations = evaluations).also {
            it.view.enterPart(null)
            runAside()
        }

    // Where [target], a point of the world, is drawn on the screen as the view stands now.
    private fun pixelOf(session: Session, target: Vec3) =
        checkNotNull(session.view.camera.project(session.viewFrame().inverse().point(target), WIDTH, HEIGHT)?.pixel)

    @Test
    fun theOtherPartsAreDrawnAsTheyWereWhereverTheViewStands() {
        val session = opened()
        val whole = session.view.drawing
        val left = session.seenAs
        val part = session.document.parts.map { it.id }.last { it != left }
        val target = Vec3(12.0, 3.0, 4.0)
        val pixel = pixelOf(session, target)
        val before = session.view.meshesMoved
        session.view.enterPart(part)
        assertTrue(aside.isEmpty(), "nothing placed behind the window")
        assertEquals(session.joined().placements[part] ?: Transform.IDENTITY, session.viewFrame(), "the view stands at the part opened")
        val opened = session.view.drawing
        // Every other part is drawn by the very volumes and meshes it was.
        val wholeBodies = whole.every.filter { ofAnotherPart(it.id) }.associateBy { it.id }
        opened.every.filter { ofAnotherPart(it.id) && opened.partOf(it.id) != left }.forEach {
            val was = checkNotNull(wholeBodies[it.id]) { "${it.id} drawn looked at whole" }
            assertTrue(was.body === it.body && was.mesh === it.mesh, "${it.id} drawn as it was")
        }
        // The part the whole was seen from was among the others already, set aside while drawn as the scene's own.
        assertEquals(0, session.view.meshesMoved - before, "no part placed among the others")
        assertEquals(0.0, pixelOf(session, target).distanceTo(pixel), 1e-6, "every point on its pixel")
        // The others stand where the assembly places them, carried to where the part opened is drawn.
        assertEquals(session.viewFrame().inverse(), opened.scene.afterSeen, "the view's frame carries the others")

        session.view.enterPart(null)
        assertTrue(aside.isEmpty(), "nothing placed behind the window")
        val back = session.view.drawing
        assertTrue(back.scene.after === opened.scene.after, "the others drawn as they were in the part")
        assertEquals(null, back.scene.afterSeen, "looked at whole, the others are drawn where they stand")
        assertEquals(0.0, pixelOf(session, target).distanceTo(pixel), 1e-6, "every point on its pixel")
        // Nothing picked lists none of the faces drawn: a large file's every face was named for its first drawing so.
        val shown = session.view.shown
        assertEquals(emptyList(), highlightedFaces(session, Selection.Empty))
        marksOf(shown, Highlights(emptyList(), emptyList(), emptySet(), whole = false), session.view.reacher(), darkColorScheme(), {
            false
        })
        assertEquals(0L, shown.work.count, "faces named for nothing picked, or to mark the faces drawn")
    }

    /**
     * The part the whole is seen from opened and left: the other parts are the very same bodies, in the same list, so
     * what the pointer looks things up in is kept whole for them: their edges, corners and faces found once.
     */
    @Test
    fun thePartSeenFromOpenedAndLeftKeepsWhatThePointerFindsOfTheOthers() {
        val session = opened()
        val part = session.seenAs
        val picks = session.view.picks
        val whole = session.view.shown
        val pickables = picks.pickablesOf(whole)
        kotlinx.coroutines.runBlocking { pickables.warm() }
        val snaps = picks.snapsOf(whole)
        snaps.warm { true }
        repeat(2) {
            session.view.enterPart(part)
            val opened = session.view.shown
            assertTrue(opened.after === whole.after, "the others drawn as they were")
            kotlinx.coroutines.runBlocking { picks.pickablesOf(opened).warm() }
            picks.snapsOf(opened).warm { true }
            session.view.enterPart(null)
            val back = session.view.shown
            kotlinx.coroutines.runBlocking { picks.pickablesOf(back).warm() }
            picks.snapsOf(back).warm { true }
        }
        val last = session.view.shown
        assertTrue(picks.snapsOf(last).found.count <= last.own.size, "only the part opened's snaps found again")
    }

    /**
     * The view put elsewhere while the file opened is evaluated, as an assembly opens looked at whole: what the engine
     * placed comes placed for where the view stood, and is placed again behind the window before the window takes it in,
     * never by the window (the RC buggy's 642 parts, 74 MB in the frame its result came in, 2026-11-19).
     */
    @Test
    fun anEvaluationPlacedForWhereTheViewStoodIsPlacedAgainBehindTheWindowBeforeItIsTakenIn() {
        holding = true
        val session = Session(checkNotNull(assemblyOf(StepSplit.of(text, "parts"), "parts.step")), "parts", evaluations = evaluations)
        session.view.enterPart(null)
        runAside()
        while (held.isNotEmpty()) held.removeFirst()()
        // Placed again where the view stood elsewhere, taken in; the others placed by the engine, never by the window.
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
     * Parts opened one after another, as a check that looks into every part of the RC buggy does: each places among the
     * others only the part the view leaves, never every other part (642 placings, five minutes of the measures' thread,
     * 2026-11-25; 641 parts placed again for each, PERF-67).
     */
    @Test
    fun partsOpenedOneAfterAnotherPlaceOnlyThePartLeft() {
        val session = opened()
        val parts = session.document.parts.map { it.id }
        val before = session.view.meshesMoved
        parts.forEach {
            session.view.enterPart(it)
            session.view.drawing
        }
        assertTrue(aside.isEmpty(), "nothing placed behind the window")
        assertTrue(session.view.meshesMoved - before <= parts.size, "meshes moved for ${parts.size} parts opened in a row")
        assertEquals(session.joined().placements[parts.last()] ?: Transform.IDENTITY, session.viewFrame(), "the view stands at the last")
    }

    private companion object {
        const val PARTS = 6
        const val WIDTH = 800
        const val HEIGHT = 600
    }
}
