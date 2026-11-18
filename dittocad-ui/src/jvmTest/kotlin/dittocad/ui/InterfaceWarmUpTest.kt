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
    }
}
