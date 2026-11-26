package dittocad.ui

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * After the warm-up, a first face picked in another model loads next to no classes on the window's thread (counted,
 * never timed): the warm-up loaded the inspector, the sizes and the action bar a pick composes.
 */
class InterfaceWarmUpTest {
    /**
     * The warm-up is drawn on the thread that runs it alone, a frame at a time, with the window's work between frames
     * (reports 631 and a "LayoutNode not found in RectList" failure: Compose posts a scene's layout callbacks to the
     * window's thread, which changed a scene drawn on a thread of its own at the same time). Here the window's work
     * between frames sends the changes made anywhere, and runs what the scenes posted to it; nothing fails, it ends,
     * and it stops at once where the user has begun.
     */
    @Test
    fun theWarmUpRunsAFrameAtATimeOnTheWindowsThreadAndEndsWithNothingFailed() {
        val failures = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        val handler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, failure -> failures += failure }
        try {
            var frames = 0
            java.awt.EventQueue.invokeAndWait {
                kotlinx.coroutines.runBlocking {
                    warmInterface {
                        frames++
                        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                    }
                }
            }
            // What the warm-up's scene posted to the window's thread runs there after it, on a closed scene.
            java.awt.EventQueue.invokeAndWait { }
            Thread.sleep(POSTED_MILLIS)
            java.awt.EventQueue.invokeAndWait { }
            assertTrue(frames > 0, "it drew frames")
            assertTrue(failures.isEmpty(), "failed: ${failures.map { it.message }}")
            var stopped = 0
            kotlinx.coroutines.runBlocking { warmInterface(stop = { true }) { stopped++ } }
            assertTrue(stopped == 0, "stopped where the user has begun, it draws nothing")
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(handler)
        }
    }

    /**
     * The warm-up's model is evaluated where its evaluations run it, the engine's thread in the app, never on the
     * window's: there it held the window's thread for most of a second as the app opened, and the first file opened
     * waited for it to be handed over. The warm-up waits for it a frame at a time, and composes once it has come.
     */
    @Test
    fun theWarmUpEvaluatesNothingOnTheWindowsThread() {
        val queued = ArrayDeque<() -> Unit>()
        val later = object : Evaluations {
            override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) {
                queued += { done(ended(work)) }
            }
        }
        java.awt.EventQueue.invokeAndWait {
            val warm = InterfaceWarmUp(later)
            val both = warm.session.evaluating && warm.other.evaluating
            assertTrue(both && queued.size == 2, "its models were evaluated where the warm-up was made")
            var waited = 0
            kotlinx.coroutines.runBlocking { warm.run(stop = { waited == WAITED }) { waited++ } }
            assertTrue(warm.session.evaluating, "its model was evaluated while it waited")
            assertTrue(queued.size == 2, "each model is evaluated once, where its evaluations run it")
            queued.removeFirst()()
            queued.removeFirst()()
            var frames = 0
            kotlinx.coroutines.runBlocking { warm.run { frames++ } }
            assertTrue(frames > 0, "once its models came, it drew frames")
        }
    }

    /**
     * The warm-up shows a part's tab and another's in turn, each composing the whole part screen anew as a tab first
     * shown does, counted in the elements panels composed: a second file's tab first shown then runs code run before,
     * where cold it held the window's thread for 402 to 605 ms on the owner's PC (2026-11-26).
     */
    @Test
    fun theWarmUpComposesAPartTabFirstShownAgainAndAgain() {
        PanelWork.by.clear()
        warmInterfaceNow()
        val composed = PanelWork.by["ElementsContent"] ?: 0
        assertTrue(composed >= TAB_TURNS, "elements panels composed: $composed")
    }

    @Test
    fun aFirstFacePickedAfterTheWarmUpLoadsNextToNoClasses() {
        warmInterfaceNow()
        val session = Session(BracketModel.document(), BracketModel.TITLE)
        val scene = ImageComposeScene(WIDTH, HEIGHT, Density(1f)) { App(Workspace(session)) }
        try {
            var time = 0L
            fun frames() = repeat(FRAMES) {
                time += FRAME_NANOS
                scene.render(time)
            }
            frames()
            val classes = ManagementFactory.getClassLoadingMXBean()
            val before = classes.totalLoadedClassCount
            session.view.select(Selection.Faces(listOf(session.scene.faces.first())))
            frames()
            val loaded = classes.totalLoadedClassCount - before
            assertTrue(loaded <= MOST, "the first face pick loaded $loaded classes")
        } finally {
            scene.close()
        }
    }

    private companion object {
        const val WIDTH = 1440
        const val HEIGHT = 900
        const val FRAMES = 4
        const val FRAME_NANOS = 16_000_000L

        // Without the warm-up it loaded 427 (2026-11-18), with it 12.
        const val MOST = 40L
        const val POSTED_MILLIS = 300L
        const val WAITED = 3

        // As many tabs shown in turn as code run that often is compiled for.
        const val TAB_TURNS = 12
    }
}
