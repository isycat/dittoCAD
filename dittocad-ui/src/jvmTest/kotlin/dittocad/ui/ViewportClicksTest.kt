package dittocad.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

/** How the viewport tells clicks apart: a double click is two clicks, and a third click starts afresh. */
@OptIn(ExperimentalTestApi::class)
class ViewportClicksTest {
    private val session = Session(SampleModel.document(), SampleModel.TITLE)

    @Test
    fun aTripleClickOpensOnceAndNeverTwice() = runComposeUiTest {
        var opened = 0
        setContent { Viewport(session, menu = {}, opens = { _, _ -> opened++ }, modifier = Modifier.size(640.dp, 480.dp).fillMaxSize()) }
        onNodeWithContentDescription("model view").performMouseInput {
            click(center)
            click(center)
            click(center)
        }
        waitForIdle()
        // The third click came soon after the second, but the second already ended a double click.
        assertEquals(1, opened, "three clicks are one double click and a single one")
    }
}
