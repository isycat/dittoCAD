package dittocad.ui

import dittocad.kernel.blend.Blends
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Camera
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The sizes a selection shows on the model are found once for what is selected and made: as the view only turns, each
 * size chooses again among the places found for it, and nothing else is found again. Counted, never timed.
 */
@Alone
class TurnedViewSizesTest {
    private fun block(profile: ProfileDefinition) = Session(Part().adding("block", ExtrudeFeature(profile, "20 mm")).first, "block")

    private fun turned(frame: Int) = Camera(Vec3(0.0, 0.0, 5.0), DISTANCE, frame * TURN, LOOKING_DOWN)

    private fun allocated(): Long {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return threads.getThreadAllocatedBytes(Thread.currentThread().threadId())
    }

    // Seen and over what a point is, as the model would answer, the same for the same point, without a ray through it:
    // what a ray costs is the face lookup's (SizePlacesScoredTest counts how few each frame asks).
    private fun viewOf(camera: Camera) = SizeView(
        camera,
        WIDTH to HEIGHT,
        { point -> point.z > SEEN_ABOVE },
        { point -> if (point.x > CLEAR_PAST) Over.AIR else Over.SAME_BODY },
        LABEL_PIXELS,
    )

    // Each size told by its key, its words and where it is drawn; what is only read off the model as it is drawn.
    private fun told(seen: SizesSeen) = seen.driven.map { listOf(it.key, it.expression, it.annotation) } to seen.notes

    /**
     * Turns the view [FRAMES] times with [session]'s selection as it is: the sizes shown are those found anew for each
     * view, found once, and a frame of them costs under [ceiling] bytes, rays through the model included.
     */
    private fun turning(session: Session, what: String, ceiling: Long) {
        val found = session.sizesKept.workedOut.let {
            session.sizesKept.found.at(viewOf(session.view.camera))
            session.sizesKept.workedOut
        }
        var bytes = 0L
        repeat(WARM + FRAMES) { frame ->
            session.view.camera = turned(frame)
            val view = viewOf(session.view.camera)
            // What asking for the bytes allocated costs itself, taken off.
            val asked = allocated().let { allocated() - it }
            val before = allocated()
            val seen = session.sizesKept.found.at(view)
            if (frame >= WARM) bytes += allocated() - before - asked
            assertEquals(told(sizesFound(session).at(view)), told(seen), "$what: frame $frame's sizes")
            assertTrue(seen.driven.isNotEmpty(), "$what shows no size at frame $frame")
        }
        assertEquals(found, session.sizesKept.workedOut, "$what: the sizes found again as the view turned")
        println("$what: ${bytes / FRAMES} bytes a frame")
        assertTrue(bytes / FRAMES < ceiling, "$what: a frame's sizes cost ${bytes / FRAMES} bytes, over $ceiling")
    }

    @Test
    fun aSelectedBlocksSizesAreFoundOnceHoweverTheViewTurns() {
        val session = block(ProfileDefinition.Rectangle("40 mm", "30 mm"))
        session.view.select(Selection.Feature(session.part.features.last().id))
        turning(session, "a block", BLOCK)
    }

    @Test
    fun aSelectedRoundBlocksSizesAreFoundOnceAndItsRadiusFollowsTheView() {
        val session = block(ProfileDefinition.Circle("10 mm"))
        session.view.select(Selection.Feature(session.part.features.last().id))
        turning(session, "a round block", ROUND)
    }

    @Test
    fun aPickedFacesSizesAreFoundOnceHoweverTheViewTurns() {
        val session = block(ProfileDefinition.Rectangle("40 mm", "30 mm"))
        val shown = session.view.shown.bodies.first()
        session.view.select(FaceKey(shown.id, shown.body.faces.first { it.name.value.endsWith("top") }))
        turning(session, "a block's top", FACE)
    }

    @Test
    fun aSelectedChamfersSizeIsFoundOnceHoweverTheViewTurns() {
        val session = block(ProfileDefinition.Rectangle("40 mm", "40 mm"))
        val body = session.evaluation.solids.getValue(BodyId("F1"))
        val edges = (0..3).map { side ->
            val faces = setOf(FaceName("F1.top"), FaceName("F1.side$side"))
            EdgeKey("F1", Blends.edgesBetween(body, FaceName("F1.top"), FaceName("F1.side$side")).single(), faces)
        }
        session.blend(Blended(edges), BlendShape.CHAMFER)
        val chamfer = session.part.features.last()
        session.update(chamfer.id) { it.copy(definition = (it.definition as BlendFeature).copy(size = "2 mm")) }
        session.view.select(Selection.Feature(chamfer.id))
        turning(session, "a chamfer", CHAMFER)
    }

    @Test
    fun anEditFindsTheSizesAgainOnce() {
        val session = block(ProfileDefinition.Rectangle("40 mm", "30 mm"))
        val feature = session.part.features.last().id
        session.view.select(Selection.Feature(feature))
        val view = SizeView(session.view.camera)
        val found = session.sizesKept.found.at(view).driven.map { it.expression }
        val before = session.sizesKept.workedOut
        session.update(feature) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "25 mm")) }
        val edited = session.sizesKept.found.at(SizeView(session.view.camera)).driven.map { it.expression }
        assertEquals(before + 1, session.sizesKept.workedOut, "the sizes found again for the edit")
        assertTrue("25 mm" in edited && "20 mm" in found, "the distance as edited: $found, then $edited")
    }

    private companion object {
        const val WARM = 20
        const val FRAMES = 200
        const val TURN = 0.01
        const val DISTANCE = 100.0
        const val LOOKING_DOWN = 0.6
        const val WIDTH = 800
        const val HEIGHT = 600
        const val LABEL_PIXELS = 40f
        const val SEEN_ABOVE = 10.0
        const val CLEAR_PAST = 10.0

        // A frame of each, the rays that ask whether a place is seen and what it is drawn over included. Before, every
        // frame found every size again: its feature's numbers read, every edge it could stand on listed, its words
        // written. See the commit for the counts.
        const val BLOCK = 2_000L
        const val ROUND = 2_600L
        const val FACE = 3_500L
        const val CHAMFER = 800L
    }
}
