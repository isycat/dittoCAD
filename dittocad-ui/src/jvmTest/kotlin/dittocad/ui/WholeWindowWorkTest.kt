package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.ScrollWheel
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import dittocad.exchange.step.Colour
import dittocad.kernel.math.Vec3
import dittocad.model.document.BlendFeature
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Material
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import dittocad.viewport.Ray
import java.lang.management.ManagementFactory
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * No pointer event and no step of an edit costs the window's thread more the more the document holds (PERF-60): the
 * whole window composed as the app composes it, the model's drawing asked for each frame, the engine on a thread of its
 * own, and the same events given among few volumes and among many, among few parts and among many, and with a material
 * set: the pointer moved over the model, clicks, the wheel, a pan, the view turned, a volume and a part picked, a part
 * dragged, a face dragged as one drag and step by step, a chamfer's size dragged, the same with the part picked whole,
 * undo and redo. The view looks at the same blocks in each, so each event meets the same model under the pointer.
 * Counted in the bytes the window's thread allocates for an event and the frame after it, never timed. Whatever a
 * handler, an overlay, a panel or the drawing comes to read of the whole document fails here, wherever in the window.
 */
@Alone
@OptIn(ExperimentalTestApi::class)
class WholeWindowWorkTest {
    /** What the document holds many of. */
    private enum class Of { VOLUMES, PARTS, VOLUMES_WITH_A_MATERIAL }

    /** [count] blocks in rows of [ROW], each a volume of one part or a part of its own. */
    private fun documentOf(count: Int, of: Of): Document = if (of == Of.PARTS) {
        val blocks = (1..count).map { i -> Part().adding("block", block()).first.copy(id = PartId("P$i"), name = "Part $i") }
        val places = blocks.mapIndexed { i, part ->
            PartPlace(part.id, listOf((i % ROW * PITCH).toDouble(), (i / ROW * PITCH).toDouble(), 0.0))
        }
        Document(parts = blocks, nextPart = count + 1, places = places)
    } else {
        val part = (0 until count).fold(Part()) { made, i ->
            made.adding("block ${i + 1}", block(listOf("${i % ROW * PITCH} mm", "${i / ROW * PITCH} mm", "0 mm"))).first
        }
        Document.of(if (of == Of.VOLUMES) part else part.updating(PAINTED) { it.copy(material = Material(Colour(RED, 0, 0))) })
    }

    private fun block(origin: List<String> = listOf("0 mm", "0 mm", "0 mm")) =
        ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = origin)

    /** The window about a session, and what its events cost. */
    private class Window(val test: ComposeUiTest, val session: Session, val settle: () -> Unit, val view: SemanticsNodeInteraction) {
        val costs = LinkedHashMap<String, Long>()
        val middle = view.fetchSemanticsNode().size.let { Offset(it.width / 2f, it.height / 2f) }

        /** Takes what the engine handed over and draws a frame. */
        fun frame() {
            settle()
            test.mainClock.advanceTimeByFrame()
            test.waitForIdle()
        }

        /** Where the pointer is at [step] of a sweep to and fro across the middle of the view. */
        fun along(step: Int) = middle + Offset((step % SWEEP - SWEEP / 2f) * PIXELS, 0f)

        fun moved(step: Int) = view.performMouseInput { moveTo(along(step), delayMillis = 0) }

        /** Counts [event] given [STEPS] times, a frame after each, once it has been given [WARM_UP] times. */
        fun counted(name: String, event: (Int) -> Unit) {
            repeat(WARM_UP) {
                event(it)
                frame()
            }
            val before = allocated()
            repeat(STEPS) {
                event(WARM_UP + it)
                frame()
            }
            costs[name] = (allocated() - before) / STEPS
        }

        private fun allocated(): Long {
            val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
            return threads.getThreadAllocatedBytes(Thread.currentThread().threadId())
        }
    }

    /** What each of the events costs the window's thread among [count], a frame included: bytes an event, by its name. */
    private fun costs(count: Int, of: Of): Map<String, Long> {
        var costs: Map<String, Long>? = null
        uiTest {
            val handed = LinkedBlockingQueue<() -> Unit>()
            val engines = EngineThread(deliver = { handed.add(it) }, engine = Executors.newSingleThreadExecutor())
            val session = Session(documentOf(count, of), "blocks", null, engines)
            val settle = { while (session.evaluating || handed.isNotEmpty()) handed.take()() }
            settle()
            val first = session.document.parts.first().id
            if (of != Of.PARTS) session.view.enterPart(first)
            settle()
            // A drawing that draws nothing: the frame is made and handed to it as to the GPU.
            val workspace = Workspace(session, modelDrawing = { _, _, _ -> })
            setContent { DittoScreen(workspace) }
            waitForIdle()
            session.view.camera = OVERHEAD
            val window = Window(this, session, settle, onNodeWithContentDescription("model view"))
            repeat(FRAMES_TO_SETTLE) { window.frame() }
            window.pointerEvents()
            if (of == Of.PARTS) window.partEvents(first)
            session.view.enterPart(first)
            window.frame()
            window.edits(first)
            settle()
            drawnAsAnew(session, first)
            engines.close()
            costs = window.costs
        }
        return checkNotNull(costs)
    }

    private fun Window.pointerEvents() {
        counted("a frame at rest") {}
        counted("the pointer moved") { moved(it) }
        counted("a click") { step -> view.performMouseInput { click(along(step)) } }
        val turned = session.view.camera
        counted("the view turned") { step -> session.view.camera = turned.orbited(TURN * (step % SWEEP), 0.0) }
        session.view.camera = turned
        counted("the wheel") { step -> view.performMouseInput { scroll(if (step % 2 == 0) -1f else 1f, ScrollWheel.Vertical) } }
        view.performMouseInput { moveTo(middle) }
        view.performMouseInput { press(MouseButton.Secondary) }
        counted("a pan") { moved(it) }
        view.performMouseInput { release(MouseButton.Secondary) }
        frame()
    }

    private fun Window.partEvents(first: PartId) {
        session.view.enterPart(null)
        frame()
        val face = session.view.shown.faces.first { session.view.drawing.partOf(it.body) == first }
        counted("a part picked") { step -> session.view.select(Selection.Part(PartId("P${1 + step % 2}"))) }
        session.view.select(Selection.Part(first))
        frame()
        val from = faceMiddle(face) + Vec3(0.0, 0.0, ABOVE)
        val drag = checkNotNull(session.partDragAt(Pick.OnFace(face), Ray(from, -Vec3.Z), Vec3.Z))
        counted("a part's drag step") { step -> session.dragPart(drag, Ray(from + Vec3(0.0, -1.0 - step * DRAGGED, 0.0), -Vec3.Z)) }
        assertTrue(!drag.blocked, "the part's drag went")
    }

    private fun Window.edits(first: PartId) {
        val block = session.view.shown.bodies.first { it.id == "F1" && session.view.drawing.partOf(it.id) == first }
        counted("a volume picked") { step ->
            session.view.select(if (step % 2 == 0) Selection.Feature(FeatureId("F1")) else Selection.Empty)
        }
        session.view.select(FaceKey(block.id, block.body.faces.first { it.name.value.endsWith("top") }))
        frame()
        counted("the pointer moved, a face picked") { moved(it) }
        val pulled = { step: Int -> assertTrue(session.dragPickedFace(if (step % 2 == 0) PULLED else -PULLED), "the face's handle drags") }
        session.beginGesture()
        counted("a face's drag step", pulled)
        session.endGesture()
        frame()
        counted("a face moved, each move an edit of its own", pulled)
        session.view.select(FaceKey(block.id, session.view.shown.bodies.first { it.id == block.id }.body.faces.first()))
        val chamfer = checkNotNull(session.chamferPickedEdge("0.5 mm"))
        frame()
        session.view.select(Selection.Feature(chamfer))
        frame()
        val resized = { step: Int ->
            val size = "%.2f mm".format(SMALLEST + GROWN * (step % SIZES))
            session.update(chamfer) { feature ->
                (feature.definition as? BlendFeature)?.let { feature.copy(definition = it.copy(size = size)) } ?: feature
            }
        }
        session.beginGesture()
        counted("a chamfer's drag step", resized)
        session.endGesture()
        frame()
        if (session.document.parts.size == 1) wholePartEvents(first, resized)
        counted("undo and redo") { step -> if (step % 2 == 0) session.undo() else session.redo() }
    }

    // The part picked whole from outside it, every volume of it lit: a pointer move and an edit step then.
    private fun Window.wholePartEvents(first: PartId, resized: (Int) -> Unit) {
        session.view.enterPart(null)
        frame()
        session.view.select(Selection.Part(first))
        frame()
        counted("the pointer moved, the whole part picked") { moved(it) }
        session.beginGesture()
        counted("a step, the whole part picked", resized)
        session.endGesture()
        session.view.enterPart(first)
        frame()
    }

    /** What is drawn of [session] after every event is what is of its document opened anew, each volume as it looks. */
    private fun drawnAsAnew(session: Session, opened: PartId) {
        val anew = Session(session.document, "blocks")
        anew.view.enterPart(opened)
        val looks = { of: Session -> of.view.shown.bodies.associate { it.id to (it.color to it.body.faces.size) } }
        assertEquals(looks(anew), looks(session), "each volume drawn, its colour and its faces")
    }

    private fun costsTheSameAmongManyAsAmongFew(of: Of) {
        val few = costs(FEW, of)
        val many = costs(MANY, of)
        println(few.keys.joinToString("\n") { "$of, $it: ${few[it]} bytes among $FEW, ${many[it]} among $MANY" })
        val over = few.keys.mapNotNull { event ->
            val each = (many.getValue(event) - few.getValue(event)) / (MANY - FEW)
            "$event costs $each bytes for each more, over $EACH_MOST".takeIf { each > EACH_MOST }
        }
        assertEquals(emptyList(), over, "among $of")
    }

    @Test
    fun noEventCostsMoreAmongManyVolumesOfAPart() = costsTheSameAmongManyAsAmongFew(Of.VOLUMES)

    @Test
    fun noEventCostsMoreAmongManyParts() = costsTheSameAmongManyAsAmongFew(Of.PARTS)

    @Test
    fun noEventCostsMoreAmongManyVolumesWhereOneHasAMaterial() = costsTheSameAmongManyAsAmongFew(Of.VOLUMES_WITH_A_MATERIAL)

    private companion object {
        const val FEW = 20
        const val MANY = 400

        // Rows short enough that the few fill the view as the many do: the pointer meets the same blocks in both.
        const val ROW = 4
        const val PITCH = 30
        const val FRAMES_TO_SETTLE = 3
        const val WARM_UP = 20
        const val STEPS = 40
        const val SWEEP = 20
        const val PIXELS = 12f
        const val TURN = 0.01
        const val ABOVE = 5.0
        const val DRAGGED = 0.1
        const val PULLED = 0.2
        const val SMALLEST = 0.3
        const val GROWN = 0.05
        const val SIZES = 10
        const val RED = 200

        // The volume given a material: another than those edited.
        val PAINTED = FeatureId("F3")

        // Looked at from above, over the first rows: the same blocks in view among few and among many.
        val OVERHEAD = Camera(Vec3(45.0, 45.0, 5.0), 100.0, 0.0, 1.5)

        // An object's header, the least anything kept for a volume or a part costs: under it, nothing is made for each.
        const val EACH_MOST = 16L
    }
}
