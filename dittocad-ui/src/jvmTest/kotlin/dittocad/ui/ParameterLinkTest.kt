package dittocad.ui

import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * A plain value typed into a size its parameter drives keeps the link: the parameter is set where the feature alone
 * reads it; where others read it too, the feature's own number is set and the heads-up place says so, never silently.
 */
class ParameterLinkTest {
    private val plate = FeatureId("F1")

    /** [value] typed into the plate's distance, as its arrow's field gives it with the plate picked. */
    private fun Session.typeDistance(value: String) {
        val distance = drivenSizes(part.feature(plate), evaluation.parameters.inScope, view.camera)
            .first { it.label == SizeField.DISTANCE.label }
        assertEquals("thickness", distance.expression.trim())
        setShownSize(null, plate, distance, value)
    }

    private fun Session.thickness() = part.parameters.single { it.name == "thickness" }.expression

    private fun Session.distance() = (part.feature(plate).definition as ExtrudeFeature).distance

    @Test
    fun aValueTypedIntoAParameterDrivenSizeSetsTheParameter() {
        val sample = Session(SampleModel.document().unlocking("thickness", "hole"), SampleModel.TITLE)
        sample.typeDistance("30 mm")
        assertEquals("30 mm", sample.thickness(), "the parameter takes the value")
        assertEquals("thickness", sample.distance().trim(), "the distance still follows it")
        assertNull(sample.view.announced)
    }

    @Test
    fun aSharedParameterStaysAndTheChangeIsSaid() {
        val sample = Session(SampleModel.document().unlocking("thickness", "hole"), SampleModel.TITLE)
        sample.setParameter("lip", "thickness / 2")
        sample.typeDistance("30 mm")
        assertEquals("20 mm", sample.thickness(), "another reads it: it stays")
        assertEquals("30 mm", sample.distance())
        assertEquals("Distance no longer follows thickness", sample.view.announced?.name)
    }
}
