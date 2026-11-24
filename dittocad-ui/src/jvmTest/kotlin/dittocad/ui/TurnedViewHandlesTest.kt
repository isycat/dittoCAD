package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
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
class TurnedViewHandlesTest {
    private class Block(profile: ProfileDefinition) {
        private val engineRuns = Executors.newSingleThreadExecutor()
        private val handed = ConcurrentLinkedQueue<() -> Unit>()
        val part = Part().adding("block", ExtrudeFeature(profile, "10 mm")).first.copy(id = PartId("P1"))
        val session = Session(Document(parts = listOf(part), nextPart = 2), "block", null, EngineThread(deliver = { handed.add(it) }, engine = engineRuns))
        val feature: FeatureId = part.features.last().id

        init {
            settle()
            session.view.enterPart(part.id)
            settle()
        }

        fun settle() {
            while (session.evaluating || handed.isNotEmpty()) handed.poll()?.invoke() ?: Thread.sleep(1)
        }

        fun close() = engineRuns.shutdown()
    }

    private fun turned(frame: Int) = Camera(Vec3(0.0, 0.0, 5.0), DISTANCE, frame * TURN, LOOKING_DOWN)

    private fun allocated(): Long {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return threads.getThreadAllocatedBytes(Thread.currentThread().threadId())
    }

    // The handles as found anew for the view [session] has now, nothing kept, and those shown, each told by where it
    // stands and moves.
    private fun anew(session: Session) = told(handlesFound(session)?.facing(session.view.camera.facing))

    private fun shown(session: Session) = told(handlesShown(session))

    private fun told(handles: Pair<FeatureId?, List<Handle>>?) =
        handles?.let { (maker, each) -> maker to each.map { listOf(it.name, it.at, it.direction, it.drags, it.of) } }

    @Test
    fun aSelectedBlocksHandlesAreFoundOnceHoweverTheViewTurns() {
        val block = Block(ProfileDefinition.Rectangle("20 mm", "20 mm"))
        val session = block.session
        session.view.select(Selection.Feature(block.feature))
        val found = session.handlesKept.workedOut.let { handlesShown(session); session.handlesKept.workedOut }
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
        repeat(TURNS) { frame ->
            session.view.camera = turned(frame * WIDE_TURN)
            assertEquals(anew(session), shown(session), "frame $frame's handles")
        }
        block.close()
    }

    @Test
    fun aPickedFacesHandlesAreFoundOnceHoweverTheViewTurns() {
        val block = Block(ProfileDefinition.Rectangle("20 mm", "20 mm"))
        val session = block.session
        val shown = session.view.shown.bodies.first()
        session.view.select(FaceKey(shown.id, shown.body.faces.first()))
        val found = session.handlesKept.workedOut.let { handlesShown(session); session.handlesKept.workedOut }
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
    }
}
