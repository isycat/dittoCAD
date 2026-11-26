package dittocad.model

import dittocad.exchange.step.StepImport
import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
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
 * Report 162 (KB-28): the cat door handle tray's inner floor, filleted along its 7 edges. Its long wall is 5.4 mm high
 * and meets the tilted floor at 80 degrees, so a 6 mm fillet's ball would touch it above its top: it rolls on the floor
 * and over the wall's top edge, as another app rolls it, and along each rounded corner from where its contact comes to the
 * corner's top edge. It matches what another app made of the same file to the project's precision: 0.0001 mm anywhere on the
 * surface, so the volume to the surface's area times that.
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

    private fun assertMatchesFusion(radius: Double, referenceVolume: Double) {
        val body = filleted(radius)
        assertEquals(emptyList(), BodyCheck.findings(body), "a sound solid at $radius mm")
        val within = body.properties.area * PRECISION
        assertTrue(
            abs(body.properties.volume - referenceVolume) <= within,
            "at $radius mm the volume is ${body.properties.volume}, another app's $referenceVolume (within $within)",
        )
    }

    @Test
    fun theTrayIsAsWritten() {
        assertTrue(abs(tray.properties.volume - SHARP) <= tray.properties.area * PRECISION, "volume ${tray.properties.volume}")
    }

    @Test
    fun aSixMillimetreFilletRollsOverTheLowWallsTopEdgeAsFusionDoes() = assertMatchesFusion(6.0, FUSION_6)

    private companion object {
        /** The project's precision, a length in millimetres. */
        const val PRECISION = 1e-4

        const val SHARP = 22461.689871663133

        /** The volume of another app's result (cat-door-handle-test-other-6.step), read as dittoCAD reads it. */
        const val FUSION_6 = 23553.167095660447
    }
}
