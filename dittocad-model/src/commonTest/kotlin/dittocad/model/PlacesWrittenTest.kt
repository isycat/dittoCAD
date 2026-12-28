package dittocad.model

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.ConstructionPick
import dittocad.model.document.Datum
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.plainStanding
import dittocad.model.evaluation.standingIn
import kotlin.test.Test
import kotlin.test.assertEquals

/** A place found on the model is kept as a decimal, with none of a double's rounding, wherever it is written. */
class PlacesWrittenTest {
    @Test
    fun aPlaceCarriedIntoAnElementIsADecimal() {
        val point = Datum.Point(listOf("0.1 mm", "1.1 mm", "0 mm"))
        val place = Transform.translation(Vec3(-0.2, -2.2, 1e-13))
        assertEquals(listOf("0.3 mm", "3.3 mm", "0 mm"), point.standingIn(place)?.location)
    }

    @Test
    fun aPlaneThroughPlacesUnlinkedIsKeptAsDecimals() {
        val frame = Frame(Vec3(TENTH_AND_TWO, 29.999999999999996, 0.0), Vec3.X, Vec3.Y)
        val standing = plainStanding(DatumGeometry.Plane(frame), Transform.IDENTITY)
        assertEquals(listOf("0.3 mm", "30 mm", "0 mm"), standing.location)
    }

    @Test
    fun aFixedLinesOriginReadsAsDecimals() {
        val line = ConstructionPick.FixedLine(listOf(TENTH_AND_TWO, 19.999999999999996, -0.0), listOf(0.0, 0.0, 1.0))
        assertEquals(listOf("0.3 mm", "20 mm", "0 mm"), line.origin)
    }

    private companion object {
        /** 0.30000000000000004, as a double writes it. */
        const val TENTH_AND_TWO = 0.1 + 0.2
    }
}
