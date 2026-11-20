package dittocad.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ModelPlace
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SpaceConstraint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** A sketch in space is drawn on the model: a click on the model in the viewport holds its point to what it was on. */
@OptIn(ExperimentalTestApi::class)
class SpaceSketchClicksTest {
    @Test
    fun aClickOnTheModelHoldsThePointToTheFaceUnderIt() = uiTest {
        val session = Session(Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "20 mm")).first, "block")
        val sketch = session.newSpaceSketch()
        setContent { Viewport(session, menu = {}, opens = { _, _ -> }, modifier = Modifier.size(640.dp, 480.dp).fillMaxSize()) }
        waitForIdle()
        // The block fills the middle of the view, which looks at it whole.
        onNodeWithContentDescription("model view").performMouseInput { click(center) }
        waitForIdle()
        val space = checkNotNull(spaceOf(session, sketch))
        assertEquals(1, space.points.size)
        val held = assertIs<SpaceConstraint.On>(space.constraints.singleOrNull(), "the point is held to the model: ${space.constraints}")
        assertIs<ModelPlace.Face>(held.place)
    }
}
