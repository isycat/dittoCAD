package dittocad.ui

import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * What a size's box holds is what the size is: an expression that reads a parameter follows it, and a plain value typed
 * over one that did is the feature's own, the parameter left as it was and the heads-up place saying so, locked or not.
 * Dragging the size is what sets a drivable parameter (ParameterLockTest).
 */
class ParameterLinkTest {
    private val plate = FeatureId("F1")
    private val hole = FeatureId("F3")

    /** [value] typed into the plate's distance, as its arrow's field gives it with the plate picked. */
    private fun Session.typeDistance(value: String) {
        val distance = drivenSizes(part.feature(plate), evaluation.parameters.inScope, view.camera)
            .first { it.label == SizeField.DISTANCE.label }
        assertEquals("thickness", distance.expression.trim())
        setShownSize(null, plate, distance, value)
    }

    private fun Session.thickness() = part.parameters.single { it.name == "thickness" }.expression

    private fun Session.distance() = (part.feature(plate).definition as ExtrudeFeature).distance

    private fun unlocked() = Session(SampleModel.document().unlocking("thickness", "hole"), SampleModel.TITLE)

    @Test
    fun aPlainValueTypedOverAParameterUnlinksTheSize() {
        val sample = unlocked()
        sample.typeDistance("30 mm")
        assertEquals("30 mm", sample.distance(), "the box's value is the size's own")
        assertEquals("20 mm", sample.thickness(), "the parameter is left as it was")
        assertEquals("Distance no longer follows thickness", sample.view.announced?.name)
    }

    @Test
    fun aPlainValueTypedOverALockedParameterUnlinksTooAndLeavesItLocked() {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        sample.typeDistance("30 mm")
        assertEquals("30 mm", sample.distance())
        assertEquals("20 mm", sample.thickness())
        assertNull(sample.question(), "nothing to unlock: the parameter is not changed")
    }

    @Test
    fun anExpressionReadingTheParameterStaysLinked() {
        val sample = unlocked()
        sample.typeDistance("thickness + 5 mm")
        assertEquals("thickness + 5 mm", sample.distance())
        assertEquals("20 mm", sample.thickness())
        assertNull(sample.view.announced, "still follows it: nothing to say")
        sample.setParameter("thickness", "10 mm")
        assertEquals("thickness + 5 mm", sample.distance(), "and follows it as it changes")
    }

    @Test
    fun aRadiusTypedIntoAPickedHolesWallUnlinksItFromItsParameter() {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        selectHoleWall(sample)
        val face = (sample.view.selection as Selection.Faces).faces.single()
        val (_, radius) = sample.faceSizeFields(face).first { (_, size) -> size?.expression?.trim() == "hole" }
        sample.setDrivenSize(hole, assertNotNull(radius), "5 mm")
        assertEquals(ProfileDefinition.Circle("5 mm"), (sample.part.feature(hole).definition as ExtrudeFeature).profile)
        assertEquals("8 mm", sample.part.parameters.single { it.name == "hole" }.expression)
        assertEquals("Radius no longer follows hole", sample.view.announced?.name)
    }
}
