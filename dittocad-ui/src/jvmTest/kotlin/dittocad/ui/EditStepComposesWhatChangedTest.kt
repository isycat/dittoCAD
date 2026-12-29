package dittocad.ui

import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import dittocad.model.document.BlendFeature
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.FaceKey
import java.lang.management.ManagementFactory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Each step of an edit composes again only the panels whose shown data changed (PERF-72): counted by Compose's own
 * trace hook, which is told of every composable that runs and of none it passes over. A panel is what runs first in a
 * pass, nothing of ours above it: whatever runs under it is its own composing again. A chamfer's size edited step by
 * step changes the model, so the viewport; the time the evaluation took, so the status; and the size, so its field in
 * the inspector and the size handle that follows it; nothing else. The same edit with the block's extrusion inspected
 * leaves the inspector as it was. The window's bytes a step are counted beside.
 */
@OptIn(ExperimentalTestApi::class, InternalComposeTracingApi::class)
@Alone
class EditStepComposesWhatChangedTest {
    private val panels = HashMap<String, Int>()

    // Every composable that ran, by its name.
    private val bodies = HashMap<String, Int>()
    private var counting = false

    private val tracer = object : CompositionTracer {
        private var depth = 0

        override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
            if (counting) {
                val name = info.substringBefore(" (")
                bodies[name] = (bodies[name] ?: 0) + 1
                if (depth == 0) panels[name] = (panels[name] ?: 0) + 1
            }
            depth++
        }

        override fun traceEventEnd() {
            depth--
        }

        override fun isTraceInProgress() = true
    }

    @AfterTest
    fun noTracer() = Composer.setTracer(null)

    @Test
    fun aChamferEditedStepByStepComposesTheViewTheStatusTheSizeFieldAndItsHandleOnly() {
        val bytes = composedEditing(inspecting = null)
        val expected = setOf(VIEWPORT, STATUS, SIZE_FIELD, SIZE_TEXT, SIZE_HANDLE, SIZE_ON_MODEL)
        assertTrue(panels.keys.all { it in expected }, "needless panels composed: ${panels.keys - expected} ($panels)")
        listOf(VIEWPORT, STATUS, SIZE_FIELD).forEach { panel ->
            assertEquals(STEPS, panels[panel], "$panel composed again once a step: $panels")
        }
        println("a chamfer's size edited: the window allocated $bytes bytes a step; composed $panels, ${bodies.values.sum()} bodies")
        // The size's own field is composed for the value it is given, and no field beside it.
        assertTrue(
            VALUE_BOX.all {
                (bodies[it] ?: 0) <= 2 * STEPS
            },
            "more than the size's field composed again: ${bodies.filterKeys { it in VALUE_BOX }}",
        )
        // The mark beside the status is drawn again, never composed.
        assertEquals(null, bodies[MARK], "the status mark composed again")
    }

    @Test
    fun theSameEditWithAnotherFeatureInspectedLeavesTheInspectorAsItWas() {
        val bytes = composedEditing(inspecting = FeatureId("F1"))
        val expected = setOf(VIEWPORT, STATUS, SIZE_HANDLE, SIZE_ON_MODEL)
        assertTrue(panels.keys.all { it in expected }, "needless panels composed: ${panels.keys - expected} ($panels)")
        println("a chamfer's size edited, the extrusion inspected: the window allocated $bytes bytes a step; composed $panels")
    }

    /** Edits a chamfer's size [STEPS] times, [inspecting] a feature else the chamfer; the window's bytes a step. */
    private fun composedEditing(inspecting: FeatureId?): Long {
        var bytes = 0L
        uiTest {
            val blocks = (1..PARTS).map { i ->
                Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
                    .copy(id = PartId("P$i"), name = "Part $i")
            }
            val places = blocks.mapIndexed { i, part -> PartPlace(part.id, listOf(i * 30.0, 0.0, 0.0)) }
            val session = Session(Document(parts = blocks, nextPart = PARTS + 1, places = places), "blocks")
            val workspace = Workspace(session)
            Composer.setTracer(tracer)
            setContent { DittoScreen(workspace) }
            settle()
            session.view.enterPart(blocks.first().id)
            settle()
            val shown = session.view.shown.bodies.first { session.view.drawing.partOf(it.id) == blocks.first().id }
            session.view.select(FaceKey(shown.id, shown.body.faces.first()))
            val chamfer = checkNotNull(session.chamferPickedEdge("0.5 mm"))
            settle()
            inspecting?.let { session.view.select(Selection.Feature(it)) }
            settle()
            session.beginGesture()
            var step = 0
            val edit = {
                // Written as a drag writes it, no nought at its end.
                val size = "%.2f".format(SMALLEST + STEP * (++step % SIZES)).trimEnd('0') + " mm"
                session.update(chamfer) { feature ->
                    (feature.definition as? BlendFeature)?.let { feature.copy(definition = it.copy(size = size)) } ?: feature
                }
                mainClock.advanceTimeByFrame()
                waitForIdle()
            }
            repeat(STEPS) { edit() }
            val start = windowBytes()
            counting = true
            repeat(STEPS) { edit() }
            counting = false
            bytes = (windowBytes() - start) / STEPS
            session.endGesture()
        }
        return bytes
    }

    // What the window's threads, the event queue's, have allocated so far.
    private fun windowBytes(): Long {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val ids = threads.allThreadIds.filter { threads.getThreadInfo(it)?.threadName?.startsWith("AWT-EventQueue") == true }
        return threads.getThreadAllocatedBytes(ids.toLongArray()).filter { it > 0 }.sum()
    }

    private fun ComposeUiTest.settle() {
        repeat(3) { mainClock.advanceTimeByFrame() }
        waitForIdle()
    }

    private companion object {
        const val PARTS = 30
        const val STEPS = 10
        const val SMALLEST = 0.3
        const val STEP = 0.05
        const val SIZES = 10
        const val VIEWPORT = "dittocad.ui.Viewport.<anonymous>"
        const val STATUS = "dittocad.ui.Status"
        const val SIZE_FIELD = "dittocad.ui.DefinitionEditor"
        const val SIZE_TEXT = "com.isycat.compose.ditto.TypedText"
        const val SIZE_HANDLE = "dittocad.ui.SizesAndHandles"

        // The size's text on the model, composed as its box is measured.
        const val SIZE_ON_MODEL =
            "androidx.compose.ui.layout.LayoutNodeSubcompositionsState.subcompose.<anonymous>.<anonymous>.<anonymous>"
        const val MARK = "dittocad.ui.StatusMark"
        val VALUE_BOX = setOf("dittocad.ui.ValueField", "androidx.compose.foundation.text.BasicTextField")
    }
}
