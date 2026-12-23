package dittocad.model

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Datum
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.fixedThrough
import dittocad.model.evaluation.inCoordinatesOf
import kotlin.test.Test
import kotlin.test.assertEquals

/** A place found on the model is kept as a decimal, with none of a double's rounding, wherever it is written. */
class PlacesWrittenTest {
    @Test
    fun aPlaceCarriedIntoAnElementIsADecimal() {
        val point = Datum.Point(listOf("0.1 mm", "1.1 mm", "0 mm"))
        val place = Transform.translation(Vec3(-0.2, -2.2, 1e-13))
        assertEquals(Datum.Point(listOf("0.3 mm", "3.3 mm", "0 mm")), inCoordinatesOf(point, place))
    }

    @Test
    fun aPlaneThroughPlacesUnlinkedIsKeptAsDecimals() {
        val frame = Frame(Vec3(TENTH_AND_TWO, 29.999999999999996, 0.0), Vec3.X, Vec3.Y)
        val places = listOf(listOf("0.3 mm", "30 mm", "0 mm"), listOf("1.3 mm", "30 mm", "0 mm"), listOf("0.3 mm", "31 mm", "0 mm"))
        assertEquals(Datum.ThroughPoints(places), fixedThrough(DatumGeometry.Plane(frame)))
    }

    @Test
    fun aFixedLinesOriginReadsAsDecimals() {
        val line = Datum.FixedLine(listOf(TENTH_AND_TWO, 19.999999999999996, -0.0), listOf(0.0, 0.0, 1.0))
        assertEquals(listOf("0.3 mm", "20 mm", "0 mm"), line.origin)
    }

    private companion object {
        /** 0.30000000000000004, as a double writes it. */
        const val TENTH_AND_TWO = 0.1 + 0.2
    }
}
