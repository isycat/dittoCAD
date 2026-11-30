package dittocad.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import dittocad.model.document.Anchor
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.sketchLinksOf
import dittocad.model.document.sketchPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/** A sketch in 3D is drawn on the model: a click on the model in the viewport links its point to where it was clicked. */
@OptIn(ExperimentalTestApi::class)
class SpaceSketchClicksTest {
    @Test
    fun aClickOnTheModelLinksThePointToTheFaceUnderIt() = uiTest {
        val session = Session(Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "20 mm")).first, "block")
        val sketch = session.sketchIn3D()
        setContent { Viewport(session, menu = {}, opens = { _, _ -> }, modifier = Modifier.size(640.dp, 480.dp).fillMaxSize()) }
        waitForIdle()
        // The block fills the middle of the view, which looks at it whole.
        onNodeWithContentDescription("model view").performMouseInput { click(center) }
        waitForIdle()
        val point = checkNotNull(sketchOf(session, sketch)).points.single()
        val links = session.document.sketchLinksOf(session.active, sketch)
        val link = assertNotNull(links.singleOrNull(), "the point is linked to the model: $links")
        assertEquals(point.id, link.handle.sketchPoint, "the point is linked to the model: $link")
        assertIs<Anchor.OnFace>(link.to)
    }
}
