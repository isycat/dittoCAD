package dittocad.model

import dittocad.exchange.step.StepImport
import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.model.files.CAT_DOOR_TRAY_STEP
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Report 162 (KB-28): the cat door handle tray's inner floor, filleted along its 7 edges. Its long wall is 5.4 mm high,
 * so a fillet larger than that rolls over the wall's top edge and never refuses. Each size
 * matches a reference made of the same file: our faces are the ball's own to the project's precision, 0.0001
 * mm anywhere on the surface, and the reference's rolled faces are B-splines fitted to the ball within the accuracy its
 * files state, so the volumes agree to the solid's area times the one and the rolled faces' area times the other. At 8
 * mm its fits lie up to 0.008 mm from the ball, each between the same edges as ours, and its volume is 0.9 mm³ above
 * ours.
 */
class CatDoorTrayFilletTest {
    private val tray: Body = StepImport.read(CAT_DOOR_TRAY_STEP).single().body

    // The floor's edges but the one it meets the 16 mm round along, and the two side walls' edges with that round.
    private val chain: List<Edge> = listOf(
        "F4.F2.bottom" to "F4.F2.side1",
        "F4.F2.bottom" to "F4.F3[F2.side1|F2.side2]",
        "F4.F2.bottom" to "F4.F2.side2",
        "F4.F2.bottom" to "F4.F3[F2.side2|F2.side3]",
        "F4.F2.bottom" to "F4.F2.side3",
        "F4.F2.side3" to "F5[F4.F2.bottom|F4.F2.side0]",
        "F4.F2.side1" to "F5[F4.F2.bottom|F4.F2.side0]",
    ).map { (first, second) -> edgeOf(first, second) }

    private fun edgeOf(first: String, second: String): Edge {
        val a = tray.faces.single { it.name.value == first }
        val b = tray.faces.single { it.name.value == second }
        return a.edges.single { it in b.edges }
    }

    private fun filleted(radius: Double): Body = when (val made = Blends.fillet(tray, chain, radius, "fillet", chain = true)) {
        is Outcome.Done -> made.value
        is Outcome.Failed -> fail("the $radius mm fillet is refused: ${made.failure.message}")
    }

    private fun assertMatchesReference(radius: Double, referenceVolume: Double) {
        val body = filleted(radius)
        assertEquals(emptyList(), BodyCheck.findings(body), "a sound solid at $radius mm")
        val rolled = body.faces.filter { it.name.value.startsWith("fillet") }.sumOf { MassProperties.of(Body(listOf(it))).area }
        val within = body.properties.area * PRECISION + rolled * REFERENCE_ACCURACY
        assertTrue(
            abs(body.properties.volume - referenceVolume) <= within,
            "at $radius mm the volume is ${body.properties.volume}, the reference's $referenceVolume (within $within)",
        )
    }

    @Test
    fun theTrayIsAsWritten() {
        assertTrue(abs(tray.properties.volume - SHARP) <= tray.properties.area * PRECISION, "volume ${tray.properties.volume}")
    }

    @Test
    fun aSixMillimetreFilletRollsOverTheLowWallsTopEdgeAsOtherCadDoes() = assertMatchesReference(6.0, REFERENCE_6)

    @Test
    fun anEightMillimetreFilletRollsOverTheLowWallsTopEdgeAsOtherCadDoes() = assertMatchesReference(8.0, REFERENCE_8)

    private companion object {
        /** The project's precision, a length in millimetres. */
        const val PRECISION = 1e-4

        const val SHARP = 22461.689871663133

        /** The volumes of the reference results, one file a radius, read as dittoCAD reads them. */
        const val REFERENCE_6 = 23553.167095660447
        const val REFERENCE_8 = 23923.301312896165

        /**
         * How near its true shape the reference states its geometry lies, in millimetres: both files' uncertainty
         * measure.
         */
        const val REFERENCE_ACCURACY = 0.01
    }
}
