package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.boolean.runOnFurtherPast
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.exchange.StepDocuments
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A face's moves made ready aside before its drag asks for them ([FaceMovesReady]): its first step while the pointer is
 * on its handle, and, as it is dragged, the step past where the walls beside it run on further. Each such step then
 * makes nothing ready itself (on a Voron toolhead's face that step took 1.9 s, 1.1 s made ready), and the drag comes to
 * the very bodies it would have alone. Nothing is worked out on the window's thread, and what is under way when the
 * pointer leaves the handle is dropped. A bottle read from a file, its B-spline band dragged, stands for a large part.
 */
class FaceMoveReadyTest {
    // What was asked to be worked out aside, run only when the test says.
    private val aside = ArrayDeque<() -> Unit>()
    private val engine = object : Evaluations {
        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) = done(ended(work))

        override fun <T : Any> runAside(work: () -> T, done: (T) -> Unit) {
            aside.addLast { done(work()) }
        }

        override val hasBesides = true
    }

    private fun session() = Session(
        StepDocuments.read(
            StepExport.write("bottle", listOf(StepSolid("bottle", bottle())), "2026-11-24T00:00:00"),
            "bottle.step",
        ).document,
        "bottle",
        evaluations = engine,
    )

    /** [session] with the bottle's band picked and the pointer on its handle: what that asks aside, waiting. */
    private fun Session.onTheBandsHandle() {
        view.select(scene.faces.single { it.face.surface is BSplineSurface })
        view.overHandle = HANDLE
        assertNotNull(handlesShown(this), "the band has a handle")
    }

    /** What was asked aside first, run. */
    private fun runFirst() = aside.removeFirst()()

    /** What [step] made ready itself: the faces beside the band made ready to be carried, counted. */
    private fun readiedBy(step: () -> Unit): Long = MoveWork.sidesReadied.let { before -> step().let { MoveWork.sidesReadied - before } }

    private fun Session.bottleNow(): Body = evaluation.bodies.values.single()

    /** Whether [a] and [b] are the same body: every corner where it is, and the volume, bit for bit. */
    private fun assertSame(a: Body, b: Body, what: String) {
        assertEquals(a.vertices.map { it.position }, b.vertices.map { it.position }, "$what: corners")
        assertEquals(MassProperties.of(a).volume, MassProperties.of(b).volume, "$what: volume")
    }

    @Test
    fun theFirstStepIsMadeReadyAsideOnTheHandleBeforeTheReach() {
        val session = session()
        val begun = MoveWork.begun
        session.onTheBandsHandle()
        assertEquals(begun, MoveWork.begun, "nothing moved on the window's thread")
        assertEquals(2, aside.size, "the first step made ready, and the reach, asked aside")
        runFirst()
        session.beginGesture()
        assertEquals(0, readiedBy { assertTrue(session.dragPickedFace(STEP)) }, "the first step takes what was made ready")
        session.endGesture()
        val alone = session()
        alone.view.select(alone.scene.faces.single { it.face.surface is BSplineSurface })
        alone.beginGesture()
        assertTrue(alone.dragPickedFace(STEP))
        alone.endGesture()
        assertSame(alone.bottleNow(), session.bottleNow(), "the band dragged with its first step made ready and without")
    }

    @Test
    fun theStepPastWhereTheWallsRunOnFurtherIsMadeReadyAsTheDragComesNear() {
        val session = session()
        val past = session.bottleNow().runOnFurtherPast(STEP)
        session.onTheBandsHandle()
        repeat(aside.size) { runFirst() }
        session.beginGesture()
        assertTrue(session.dragPickedFace(STEP))
        assertTrue(past.isFinite() && past > STEP, "the walls beside the band run on further past $past")
        assertNotNull(handlesShown(session), "the handle, held, is drawn again")
        repeat(aside.size) { runFirst() }
        assertEquals(0, readiedBy { assertTrue(session.dragPickedFace(past * BEYOND - STEP)) }, "made ready as the drag came near")
        session.endGesture()
        assertEquals(emptyList(), session.evaluation.problems)
    }

    @Test
    fun whatIsUnderWayWhenThePointerLeavesTheHandleIsDropped() {
        val session = session()
        session.onTheBandsHandle()
        session.view.overHandle = null
        val begun = MoveWork.begun
        runFirst()
        assertEquals(begun, MoveWork.begun, "no move begun for a handle the pointer has left")
        session.view.overHandle = HANDLE
        assertNotNull(handlesShown(session))
        assertEquals(2, aside.size, "asked for again as the pointer comes back, behind the reach still waiting")
    }

    /**
     * A bottle turned about its axis, as a beer bottle's file writes its bands: a cylinder, a cubic band that leaves it
     * upright and runs into a cone along the cone's own slope, the cone up to a flat top.
     */
    private fun bottle(): Body {
        val (foot, neck, top) = listOf(Vec2(RADIUS, SHOULDER), Vec2(NECK_RADIUS, NECK), Vec2(TOP_RADIUS, HEIGHT))
        val slope = (top - neck).let { it * (1.0 / it.length) }
        val band = BSplineCurve(
            3,
            listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
            listOf(foot, foot + Vec2(0.0, REACH), neck - slope * REACH, neck).map { Vec3(it.x, it.y, 0.0) },
        )
        val outline = listOf(
            Segment.LineTo(Vec2(RADIUS, 0.0)),
            Segment.LineTo(foot),
            Segment.CurveTo(neck, band),
            Segment.LineTo(top),
            Segment.LineTo(Vec2(0.0, HEIGHT)),
            Segment.LineTo(Vec2(0.0, 0.0)),
        )
        return Solids.revolve(
            Profile(ProfileLoop.Path(Vec2(0.0, 0.0), outline)),
            Frame.WORLD,
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "bottle",
        )
            .orThrow()
    }

    private companion object {
        const val HANDLE = "the band's handle"
        const val STEP = 0.05

        // How far past where the walls run on further the drag goes, as a share of that: within the next reach.
        const val BEYOND = 1.2
        const val RADIUS = 30.0
        const val SHOULDER = 20.0
        const val NECK_RADIUS = 20.0
        const val NECK = 35.0
        const val TOP_RADIUS = 14.0
        const val HEIGHT = 60.0
        const val REACH = 5.0
    }
}
