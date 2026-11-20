package dittocad.model

import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.numbers.LengthUnit
import dittocad.numbers.Notation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** A problem the kernel found keeps its sizes as sizes, for the window to write in the user's units. */
class ProblemSizesTest {
    @Test
    fun aProblemKeepsTheKernelsSizesForTheUsersUnits() {
        val (document, flat) = Part().adding("flat", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "10 mm"), "0.00000005 mm"))
        val problem = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(document).outcomes[flat]).problem
        val inches = Notation(lengthUnit = LengthUnit.INCH)
        // 0 is where an extrusion's tool starts, and no failure (owner, 2026-11-20): one thinner than the kernel holds is.
        assertEquals("an extrusion of 0.00000005 mm has no thickness", problem.message, "in millimetres where no reader says")
        assertEquals("an extrusion of 0.00000000197 in has no thickness", problem.said.written(inches))
        assertEquals("use a distance larger than 0.00000000394 in", problem.fix?.written(inches))
    }
}
