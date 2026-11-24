package dittocad.ui

import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A length on the model reads as its magnitude, never "-50": a number negated whole, its sign the way it goes, is shown
 * and typed without the minus, and set keeping it.
 */
class NegatedSizesTest {
    private val plate = FeatureId("F1")

    private fun sample(distance: String): Session {
        val part = SampleModel.document().updating(plate) {
            it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = distance))
        }
        return Session(part.unlocking("thickness"), SampleModel.TITLE)
    }

    private fun Session.distance() =
        drivenSizes(part.feature(plate), evaluation.parameters.inScope, view.camera).single { it.label == SizeField.DISTANCE.label }

    private fun Session.written() = (part.feature(plate).definition as ExtrudeFeature).distance

    @Test
    fun aNegatedNumberReadsAndIsTypedAsItsMagnitudeAndKeepsItsSignWhenSet() {
        val session = sample("-15 mm")
        val size = session.distance()
        assertEquals("15", size.annotation.text)
        assertEquals("15 mm", size.expression, "typed over as its magnitude")
        session.setDrivenSize(plate, size, "30 mm")
        assertEquals("-30 mm", session.written(), "set the same way it went")
    }

    @Test
    fun aNegatedParameterReadsAsTheParameterAndAPlainValueTypedOverItKeepsTheSign() {
        val session = sample("-thickness")
        val size = session.distance()
        assertEquals("thickness = 20", size.annotation.text)
        session.setDrivenSize(plate, size, "25 mm")
        assertEquals("-25 mm", session.written(), "the typed value, the same way it went")
        assertEquals("20 mm", session.part.parameters.single { it.name == "thickness" }.expression, "the parameter as it was")
    }

    @Test
    fun magnitudesAreTakenOnlyFromAWholeNegation() {
        assertEquals("50 mm", magnitudeOf("-50 mm"))
        assertEquals("a + b", magnitudeOf("-(a + b)"))
        assertEquals("-a + b", magnitudeOf("-a + b"), "the minus applies to a alone")
        assertEquals("-(a) + (b)", magnitudeOf("-(a) + (b)"))
        assertEquals("-30", negating("30"))
        assertEquals("-(a + b)", negating("a + b"))
        assertTrue(negating("-5 mm") == "5 mm", "typed negative, it turns round")
    }
}
