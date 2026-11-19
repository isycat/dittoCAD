package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The ui-check's orbit starts beside the model, where no face is: asked of the model's geometry, so a shaded side as grey
 * as the background is never taken for it (the RC buggy's orbit pulled a face once the default material was metallic).
 */
class OrbitStartTest {
    @Test
    fun theOrbitStartsWhereNoFaceIsHoweverGreyTheModelIsDrawn() {
        val centre = Offset(100f, 100f)
        val darkSide = Offset(102f, 100f)
        val beside = Offset(160f, 100f)
        val model = setOf(centre, darkSide)
        // Every pixel looks plain, the model's dark side too: only the geometry tells them apart.
        val start = emptyPoint(listOf(centre, darkSide, beside), centre, onModel = { it in model }, plain = { true })
        assertEquals(beside, start)
        assertEquals(
            null,
            emptyPoint(listOf(centre), centre, onModel = {
                it in model
            }, plain = { true }),
            "none where the model fills all",
        )
    }
}
