package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec3
import dittocad.viewport.Annotation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A size open for typing on the model is the same box, focused and holding what is typed, however the sizes beside it
 * change as the model is made again: one gone or come before it in the list never closes it or loses a key typed.
 */
@OptIn(ExperimentalTestApi::class)
class SizeBoxKeptTest {
    @Test
    fun anOpenSizeKeepsItsKeysWhenASizeBeforeItGoesAndComes() = uiTest {
        val camera = Session(SampleModel.document(), SampleModel.TITLE).view.camera
        val (width, height) = 400 to 300
        fun size(key: String, at: Vec3) = DrivenSize(key, "10 mm", Annotation.Note(at, "10", fixed = true))
        val before = size("before", Vec3(0.0, 0.0, 20.0))
        val open = size("open", Vec3(70.0, 0.0, 20.0))
        var driven by mutableStateOf(listOf(before, open))
        var closed = 0
        setContent {
            MaterialTheme {
                Box(Modifier.size(width.dp, height.dp)) {
                    Dimensions(emptyList(), camera, width, height, driven = driven, editing = open.key, closed = { closed++ })
                }
            }
        }
        waitForIdle()
        fun field() = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(SIZE_EDITOR)))
        field().assertIsFocused()
        field().performTextInput("1")
        driven = listOf(open)
        waitForIdle()
        field().performTextInput("2")
        driven = listOf(before, open)
        waitForIdle()
        field().performTextInput("3")
        waitForIdle()
        field().assertIsFocused()
        val typed = field().fetchSemanticsNode().config[SemanticsProperties.EditableText].text
        assertTrue(typed.startsWith("123"), "every key typed is kept: $typed")
        assertEquals(0, closed, "the box was never closed")
    }
}
