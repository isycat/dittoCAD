package dittocad.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The pointer's rate never adds work (docs/ux-standards.md, "The pointer's rate"): the interface reads the pointer's
 * events in one place, PointerSteps.kt with PerFrame.kt, which hands everything else steps, a frame's moves and wheel
 * turns merged into one. Any other file of the interface that reads them itself, or follows a drag or the wheel by
 * Compose's own gestures, fails here: it takes [pointerSteps], [pointerPresses], [pinchSteps], [dragEachFrame] or [taps] instead.
 */
class PointerInputRuleTest {
    @Test
    fun onlyTheInputLayerReadsThePointer() {
        val reading = SOURCES.map { File(it).canonicalFile }.filter { it.isDirectory }
            .flatMap { root -> root.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.toList() }
            .filter { it.name !in LAYER && RAW.containsMatchIn(it.readText()) }
            .map { it.name }.sorted()
        assertEquals(emptyList(), reading, "read the pointer's events outside the input layer")
    }

    private companion object {
        val SOURCES = listOf("src/commonMain/kotlin", "src/jvmMain/kotlin", "src/wasmJsMain/kotlin")
        val RAW = Regex(
            """\.pointerInput\(|\.pinches\(|onPointerEvent\(|awaitPointerEvent|awaitEachGesture|detect\w*Gestures|\.draggable\(|""" +
                """PointerEventType\.(Move|Scroll)""",
        )
        val LAYER = setOf("PointerSteps.kt", "PerFrame.kt")
    }
}
