package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import jdk.jfr.Recording
import jdk.jfr.consumer.RecordingFile
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

private const val WIDTH = 640
private const val HEIGHT = 400
private const val BODIES = 12

/** Frames of the model turned after its first picture: the first turn after opening. */
private const val TURNS = 60

/**
 * After the warm-up a view draws as the app starts ([warmUpFrames]), a model's first picture and first turn link no
 * native call: every foreign function the frames call was linked by the warm-up, so none is linked (a class made for
 * its stub, its method handles specialised) while the model first turns. Counted from the JVM's own class loading
 * events, never timed.
 */
class WarmUpTest {
    private val bodies = (0 until BODIES).map { index ->
        val at = Frame(Vec3((index % 4) * 70.0, (index / 4) * 50.0, 0.0), Vec3.X, Vec3.Y)
        val solid = Solids.cylinder(12.0, 40.0, "part $index", at).orThrow()
        SceneBody("body $index", solid, Tessellator(0.01).mesh(solid).orThrow(), Rgb(205, 209, 238))
    }
    private val scene = Scene(bodies)
    private val camera = Camera.framing(bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
    private val look = Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0)

    private fun frame(turn: Int) = ModelFrame(
        scene,
        emptyList(),
        look,
        Framing(camera.orbited(0.02 * turn, 0.0), WIDTH, HEIGHT),
        Backdrop(BACKGROUND, null),
        emptyList(),
    )

    @Test
    fun theFirstTurnAfterTheWarmUpLinksNoNativeCall() {
        OffscreenView().warmUp()
        val view = OffscreenView()
        val file = Files.createTempFile("warm-up", ".jfr")
        try {
            Recording().use { recording ->
                recording.enable("jdk.ClassDefine")
                recording.enable("jdk.ClassLoad")
                recording.start()
                (0..TURNS).forEach { view.drawOnly(frame(it)) }
                recording.stop()
                recording.dump(file)
            }
            val loaded = RecordingFile.readAllEvents(file).mapNotNull { event ->
                runCatching { event.getClass("loadedClass")?.name ?: event.getClass("definedClass")?.name }.getOrNull()
            }.distinct()
            val stubs = loaded.filter { "DowncallStub" in it }
            println("the first picture and $TURNS turns after the warm-up loaded ${loaded.size} classes, ${stubs.size} downcall stubs")
            assertEquals(emptyList(), stubs, "native calls linked in the first turn after the warm-up")
        } finally {
            Files.deleteIfExists(file)
        }
    }
}
