package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Cutting
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Keep
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The pieces a cutting plane leaves stay where the volume stood: its location and rotation place the plane, never them. */
class CutPiecesStandTest {
    /** A 40 x 20 x 10 block from the origin. */
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "10 mm")).first

    /** The centres, along X, of what a plane leaves that is turned about Y until its normal is +X, 10 mm along X. */
    private fun centres(keep: Keep): List<Vec3> {
        val (part, cut) = block.adding("cut", ConstructionFeature(Datum.Plane(), cutting = Cutting(keep = keep)))
        val placed = part.updating(cut) {
            it.copy(location = listOf("10 mm", "5 mm", "3 mm"), rotation = listOf("0 deg", "90 deg", "0 deg"))
        }
        val evaluation = Evaluator().evaluate(placed)
        assertEquals(emptyList(), evaluation.problems)
        return evaluation.solids.values.map { MassProperties.of(it).centroid }.sortedBy { it.x }
    }

    private fun assertStand(expected: List<Vec3>, actual: List<Vec3>) {
        assertEquals(expected.size, actual.size, "$actual")
        expected.zip(actual).forEach { (one, other) -> assertTrue((one - other).length < 1e-9, "expected $expected, got $actual") }
    }

    @Test
    fun aPlaneWithItsOwnLocationAndRotationMovesNoPieceItCutsOff() {
        val (behind, inFront) = Vec3(5.0, 10.0, 5.0) to Vec3(25.0, 10.0, 5.0)
        assertStand(listOf(behind, inFront), centres(Keep.BOTH))
        assertStand(listOf(behind), centres(Keep.BEHIND))
        assertStand(listOf(inFront), centres(Keep.IN_FRONT))
    }
}
