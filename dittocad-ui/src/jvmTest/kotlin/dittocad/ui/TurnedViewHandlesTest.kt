package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.sphere
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import java.lang.management.ManagementFactory
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The handles a selection shows are found once for what is selected and made: as the view only turns, the side of a
 * size shown is chosen again, and nothing else is found again. Counted, never timed.
 */
@Alone
class TurnedViewHandlesTest {
    private class Block(made: Part) {
        constructor(profile: ProfileDefinition) : this(Part().adding("block", ExtrudeFeature(profile, "10 mm")).first)

        private val engineRuns = Executors.newSingleThreadExecutor()
        private val engines = EngineThread(deliver = { handed.add(it) }, engine = engineRuns)
        private val handed = ConcurrentLinkedQueue<() -> Unit>()
        val part = made.copy(id = PartId("P1"))
        val session =
            Session(
                Document(parts = listOf(part), nextPart = 2),
                "block",
                null,
                engines,
            )
        val feature: FeatureId = part.features.last().id

        init {
            settle()
            session.view.enterPart(part.id)
            settle()
        }

        fun settle() {
            while (session.evaluating || handed.isNotEmpty()) handed.poll()?.invoke() ?: Thread.sleep(1)
        }

        fun close() = engines.close()
    }

    private fun turned(frame: Int) = Camera(Vec3(0.0, 0.0, 5.0), DISTANCE, frame * TURN, LOOKING_DOWN)

    private fun allocated(): Long {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return threads.getThreadAllocatedBytes(Thread.currentThread().threadId())
    }

    // The handles as found anew for the view [session] has now, nothing kept, and those shown, each told by where it
    // stands and moves.
    private fun anew(session: Session) = told(handlesFound(session)?.seenBy(session.view.camera))

    private fun shown(session: Session) = told(handlesShown(session))

    private fun told(handles: Pair<FeatureId?, List<Handle>>?) =
        handles?.let { (maker, each) -> maker to each.map { listOf(it.name, it.at, it.direction, it.drags, it.of) } }

    @Test
    fun aSelectedBlocksHandlesAreFoundOnceHoweverTheViewTurns() {
        val block = Block(ProfileDefinition.Rectangle("20 mm", "20 mm"))
        val session = block.session
        session.view.select(Selection.Feature(block.feature))
        val found = session.handlesKept.workedOut.let {
            handlesShown(session)
            session.handlesKept.workedOut
        }
        var bytes = 0L
        repeat(FRAMES) { frame ->
            session.view.camera = turned(frame)
            // What asking for the bytes allocated costs itself, taken off.
            val asked = allocated().let { allocated() - it }
            val before = allocated()
            handlesShown(session)
            bytes += allocated() - before - asked
            assertEquals(anew(session), shown(session), "frame $frame's handles")
        }
        assertEquals(found, session.handlesKept.workedOut, "the handles found again as the view turned")
        assertTrue(bytes / FRAMES < PER_FRAME, "a frame's handles cost ${bytes / FRAMES} bytes, over $PER_FRAME")
        block.close()
    }

    @Test
    fun theSideOfASizeShownIsTheOneTurnedToTheEyeAsTheViewTurns() {
        val block = Block(ProfileDefinition.Rectangle("20 mm", "20 mm"))
        val session = block.session
        session.view.select(Selection.Feature(block.feature))
        session.view.camera = Camera(Vec3(0.0, 0.0, 5.0), DISTANCE, 0.0, LOOKING_DOWN)
        val fromAbove = checkNotNull(handlesShown(session)).second.map { it.at }
        session.view.camera = Camera(Vec3(0.0, 0.0, 5.0), DISTANCE, 0.0, -LOOKING_DOWN)
        val fromBelow = checkNotNull(handlesShown(session)).second.map { it.at }
        assertNotEquals(fromAbove, fromBelow, "the sides shown from above and below")
        assertEquals(anew(session)?.second?.map { it[1] }, fromBelow, "the sides shown from below")
        block.close()
    }

    @Test
    fun aRoundBlocksRadiusFollowsTheViewAsItTurns() {
        val block = Block(ProfileDefinition.Circle("10 mm"))
        val session = block.session
        session.view.select(Selection.Feature(block.feature))
        val radius = { checkNotNull(handlesShown(session)).second.single { it.name == HandleName.RADIUS }.at }
        val first = radius()
        repeat(TURNS) { frame ->
            session.view.camera = turned(frame * WIDE_TURN)
            assertEquals(anew(session), shown(session), "frame $frame's handles")
        }
        assertNotEquals(first, radius(), "the radius's handle as the view turned")
        block.close()
    }

    @Test
    fun aRoundBlocksHandlesAreFoundOnceThoughItsRadiusFollowsTheView() =
        foundOnceTurning(Block(ProfileDefinition.Circle("10 mm")), "a round block")

    @Test
    fun aSketchedDiscsHandlesAreFoundOnceThoughItsWallFollowsTheView() {
        val (withCentre, centre) = SketchDefinition().addingPoint(0.0, 0.0)
        val circle = withCentre.addingCurve { SketchCurve.Circle(it, centre, 10.0) }.first
        val (sketched, sketch) = Part().adding("disc sketch", SketchFeature(circle))
        val disc = sketched.adding("disc", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "10 mm")).first
        foundOnceTurning(Block(disc), "a sketched disc")
    }

    @Test
    fun aBallsHandlesAreFoundOnceThoughItsRadiusFollowsTheView() =
        foundOnceTurning(Block(Part().adding("ball", sphere("10 mm")).first), "a ball")

    /**
     * Turns the view with [block]'s feature selected: the handles shown are those found anew for each view, placed by
     * it where it places them, found once, and a frame of them costs under [ROUND_PER_FRAME] bytes.
     */
    private fun foundOnceTurning(block: Block, what: String) {
        val session = block.session
        session.view.select(Selection.Feature(block.feature))
        val found = session.handlesKept.workedOut.let {
            handlesShown(session)
            session.handlesKept.workedOut
        }
        var bytes = 0L
        repeat(FRAMES) { frame ->
            session.view.camera = turned(frame)
            val asked = allocated().let { allocated() - it }
            val before = allocated()
            handlesShown(session)
            bytes += allocated() - before - asked
            assertEquals(anew(session), shown(session), "$what: frame $frame's handles")
        }
        val round = shown(session)?.second.orEmpty().map { it[0].toString() }
        assertTrue(round.any { it == HandleName.RADIUS || "Circle" in it }, "$what's round handle, among $round")
        assertEquals(found, session.handlesKept.workedOut, "$what: the handles found again as the view turned")
        println("$what: ${bytes / FRAMES} bytes a frame")
        assertTrue(bytes / FRAMES < ROUND_PER_FRAME, "$what: a frame's handles cost ${bytes / FRAMES} bytes, over $ROUND_PER_FRAME")
        block.close()
    }

    @Test
    fun aPickedFacesHandlesAreFoundOnceHoweverTheViewTurns() {
        val block = Block(ProfileDefinition.Rectangle("20 mm", "20 mm"))
        val session = block.session
        val shown = session.view.shown.bodies.first()
        session.view.select(FaceKey(shown.id, shown.body.faces.first()))
        val found = session.handlesKept.workedOut.let {
            handlesShown(session)
            session.handlesKept.workedOut
        }
        repeat(FRAMES) { frame ->
            session.view.camera = turned(frame)
            assertEquals(anew(session), shown(session), "frame $frame's handles")
        }
        assertEquals(found, session.handlesKept.workedOut, "the handles found again as the view turned")
        block.close()
    }

    private companion object {
        const val FRAMES = 200
        const val TURNS = 12
        const val WIDE_TURN = 50
        const val TURN = 0.01
        const val DISTANCE = 100.0
        const val LOOKING_DOWN = 0.6

        // Choosing the side of each size the eye sees, from the handles found: every handle was found again, its
        // feature's numbers read and its parameters' locks listed, about 2.6 KB a frame.
        const val PER_FRAME = 400L

        // The radius placed again for the view, the rest kept: before, every handle was found again, as a block's were.
        const val ROUND_PER_FRAME = 1_000L
    }
}
